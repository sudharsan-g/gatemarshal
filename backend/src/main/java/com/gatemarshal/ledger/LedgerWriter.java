package com.gatemarshal.ledger;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.drift.DriftStateCodec;
import com.gatemarshal.github.api.GitHubApiException;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.TrackerClient;

import lombok.extern.slf4j.Slf4j;

/**
 * Writes a merged PR into the ledger repo (T26): one commit per merge, e.g. "PAY-12: merged PR #11
 * (1 drift fixed, 1 accepted)", then a short reply on the PR with the commit's link. Uses the drift
 * check stored in GateMarshal's PR comment, so it records exactly what reviewers saw and accepted.
 */
@Slf4j
@Component
public class LedgerWriter {

    private static final int ATTEMPTS = 3;
    private static final Pattern SPRINT_NUMBER = Pattern.compile("(\\d+)\\D*$");
    private static final String EMPTY_LEDGER = "{\"version\": 1, \"baseline\": {}, \"services\": [], \"stories\": [], \"rules\": []}";

    private final GitHubClient github;
    private final DriftStateCodec codec;
    private final TrackerClient tracker;
    private final Clock clock;
    private final String ledgerRepo;
    private final String branch;
    private final String mergedInto;

    public LedgerWriter(GitHubClient github, DriftStateCodec codec, TrackerClient tracker, Clock clock,
            @Value("${gatemarshal.ledger.repo:}") String ledgerRepo, @Value("${gatemarshal.ledger.branch:main}") String branch,
            @Value("${gatemarshal.ledger.record-merges-into:main}") String mergedInto) {
        this.github = github;
        this.codec = codec;
        this.tracker = tracker;
        this.clock = clock;
        this.ledgerRepo = ledgerRepo == null ? "" : ledgerRepo.strip();
        this.branch = branch;
        this.mergedInto = mergedInto;
    }

    public void onMerged(PullRequestEventDto e) {
        RepoRefDto repo = e.getRepo();
        String where = repo.getFullName() + "#" + e.getNumber();
        if (!ledgerRepo.contains("/")) {
            log.info("{}: merged, but LEDGER_REPO is not set, so nothing is recorded", where);
            return;
        }
        if (!mergedInto.equals(e.getBaseRef())) {
            log.info("{}: merged into {}, not {}: not recorded in the ledger", where, e.getBaseRef(), mergedInto);
            return;
        }
        Optional<DriftCheckState> found = github.getGateMarshalComment(repo, e.getNumber()).flatMap(c -> codec.read(c.getBody()));
        if (found.isEmpty() || DriftResult.NO_STORY.equals(found.get().getResult().getVerdict())) {
            log.info("{}: merged without a story check (no story, or checked before T23): not recorded", where);
            return;
        }
        DriftCheckState state = found.get();
        if (!state.getHeadSha().equals(e.getHeadSha())) {
            github.postPullRequestComment(repo, e.getNumber(), "GateMarshal didn't record this merge in the ledger: "
                    + "its last check was for `" + shortSha(state.getHeadSha()) + "`, but `" + shortSha(e.getHeadSha())
                    + "` was merged.");
            log.warn("{}: merged {} but the last check was for {}: not recorded", where, e.getHeadSha(), state.getHeadSha());
            return;
        }

        MergeFactsDto facts = facts(e, state);
        RepoRefDto ledger = RepoRefDto.builder().owner(ledgerRepo.substring(0, ledgerRepo.indexOf('/')))
                .name(ledgerRepo.substring(ledgerRepo.indexOf('/') + 1)).installationId(repo.getInstallationId()).build();
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            String parent = github.resolveCommit(ledger, branch);
            String index = github.getFileContent(ledger, "ledger.json", parent).orElse(EMPTY_LEDGER);
            LedgerChangeDto change = LedgerUpdate.apply(index, facts, path -> github.getFileContent(ledger, path, parent));
            if (change.isAlreadyRecorded()) {
                log.info("{}: already in the ledger", where);
                return;
            }
            try {
                String sha = github.commitFiles(ledger, branch, parent, change.getFiles(), change.getMessage());
                String url = "https://github.com/" + ledgerRepo + "/commit/" + sha;
                github.postPullRequestComment(repo, e.getNumber(), "Recorded in the ledger: [" + change.getMessage() + "]("
                        + url + ")" + notes(change));
                log.info("{}: recorded in {} as {} '{}' ({} files)", where, ledgerRepo, shortSha(sha), change.getMessage(),
                        change.getFiles().size());
                return;
            } catch (GitHubApiException ex) {
                if (ex.getStatus() != 422 || attempt == ATTEMPTS) {
                    throw ex;
                }
                log.info("{}: the ledger moved on while recording (attempt {}), trying again", where, attempt);
            }
        }
    }

    /** What the reply adds about rules: new ones to confirm, and ones not recorded (T27). */
    static String notes(LedgerChangeDto change) {
        StringBuilder notes = new StringBuilder();
        if (!change.getAwaitingRules().isEmpty()) {
            notes.append("\n\nNew rules waiting for a tech lead to confirm them: ")
                    .append(String.join(", ", change.getAwaitingRules().stream().map(k -> "`" + k + "`").toList()))
                    .append(". Drift checks use them once confirmed.");
        }
        if (!change.getUnverifiedRules().isEmpty()) {
            notes.append("\n\nNot recorded, because their code wasn't found at the merged commit: ")
                    .append(String.join(", ", change.getUnverifiedRules().stream().map(k -> "`" + k + "`").toList()))
                    .append('.');
        }
        return notes.toString();
    }

    private MergeFactsDto facts(PullRequestEventDto e, DriftCheckState state) {
        StoryDto story = null;
        if (tracker.isConfigured()) {
            try {
                story = tracker.findStory(state.getStoryKey()).orElse(null);
            } catch (RuntimeException ex) {
                log.warn("{}#{}: could not read {} for the ledger: {}", e.getRepo().getFullName(), e.getNumber(),
                        state.getStoryKey(), ex.getMessage());
            }
        }
        return MergeFactsDto.builder()
                .owner(e.getRepo().getOwner())
                .service(e.getRepo().getName())
                .pullRequestNumber(e.getNumber())
                .pullRequestUrl("https://github.com/" + e.getRepo().getFullName() + "/pull/" + e.getNumber())
                .mergeCommitSha(e.getMergeCommitSha())
                .mergedOn(LocalDate.ofInstant(clock.instant(), clock.getZone()))
                .state(state)
                .storySummary(story == null ? null : story.getSummary())
                .storyDescription(story == null ? null : story.getDescription())
                .epicKey(story == null ? null : story.getEpicKey())
                .sprint(story == null ? null : sprintNumber(story.getSprintName()))
                .build();
    }

    /** "ShopFlow Sprint 8" is 8; no number, no sprint. */
    static Integer sprintNumber(String sprintName) {
        if (sprintName == null) {
            return null;
        }
        Matcher m = SPRINT_NUMBER.matcher(sprintName.strip());
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }
}
