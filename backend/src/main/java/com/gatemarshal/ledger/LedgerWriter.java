package com.gatemarshal.ledger;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.audit.AuditEventDto;
import com.gatemarshal.audit.AuditEventType;
import com.gatemarshal.audit.AuditLog;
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
    private final AuditLog audit;

    public LedgerWriter(GitHubClient github, DriftStateCodec codec, TrackerClient tracker, Clock clock,
            @Value("${gatemarshal.ledger.repo:}") String ledgerRepo, @Value("${gatemarshal.ledger.branch:main}") String branch,
            @Value("${gatemarshal.ledger.record-merges-into:main}") String mergedInto, AuditLog audit) {
        this.github = github;
        this.codec = codec;
        this.tracker = tracker;
        this.clock = clock;
        this.ledgerRepo = ledgerRepo == null ? "" : ledgerRepo.strip();
        this.branch = branch;
        this.mergedInto = mergedInto;
        this.audit = audit;
    }

    private void audit(PullRequestEventDto e, String storyKey, String outcome, String summary) {
        audit.record(AuditEventDto.builder().type(AuditEventType.LEDGER).repo(e.getRepo().getFullName())
                .pullRequest(e.getNumber()).storyKey(storyKey).headSha(e.getHeadSha()).outcome(outcome).summary(summary).build());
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
            audit(e, state.getStoryKey(), "not recorded", "Merged " + shortSha(e.getHeadSha()) + ", but the last check was for "
                    + shortSha(state.getHeadSha()));
            return;
        }

        MergeFactsDto facts = facts(e, state);
        commit(repo, where, (index, read) -> {
            LedgerChangeDto change = LedgerUpdate.apply(index, facts, read);
            return change.isAlreadyRecorded() ? null : change;
        }).ifPresentOrElse(done -> {
            github.postPullRequestComment(repo, e.getNumber(),
                    "Recorded in the ledger: [" + done.change.getMessage() + "](" + done.url + ")" + notes(done.change));
            audit(e, state.getStoryKey(), "recorded", done.change.getMessage() + " (" + done.url + ")");
        }, () -> log.info("{}: already in the ledger", where));
    }

    /**
     * T30: a reviewer confirms or drops the rules this merged PR added. Returns the reply for the PR:
     * the ledger commit, or why nothing changed.
     */
    public String reviewRules(RepoRefDto repo, int number, RuleReview.Request request) {
        String where = repo.getFullName() + "#" + number;
        if (!ledgerRepo.contains("/")) {
            return "GateMarshal has no ledger set up (LEDGER_REPO), so there are no rules to confirm.";
        }
        String[] problem = {null};
        Optional<Committed> done = commit(repo, where, (index, read) -> {
            RuleReview.Outcome outcome = RuleReview.apply(index, request, read);
            problem[0] = outcome.getProblem();
            return outcome.getChange();
        });
        if (done.isEmpty()) {
            return "@" + request.getBy() + ", " + Character.toLowerCase(problem[0].charAt(0)) + problem[0].substring(1);
        }
        return "Recorded in the ledger: [" + done.get().change.getMessage() + "](" + done.get().url + ")"
                + (request.isDrop() ? "" : "\n\nDrift checks now use " + (request.getRuleKeys().size() == 1 && !request.isAllRules()
                        ? "this rule." : "these rules."));
    }

    /** Whether a ledger repo is set up (LEDGER_REPO). */
    public boolean isConfigured() {
        return ledgerRepo.contains("/");
    }

    /** The ledger's index (ledger.json) as it is now, or an empty ledger if the repo has none yet. */
    public String readIndex(RepoRefDto repo) {
        RepoRefDto ledger = ledgerRef(repo);
        return github.getFileContent(ledger, "ledger.json", github.resolveCommit(ledger, branch)).orElse(EMPTY_LEDGER);
    }

    /** What recording a baseline did: the ledger commit's link, or why nothing was committed. */
    @lombok.Value
    @lombok.Builder
    public static class BaselineRecorded {
        String url;
        String message;
        BaselineUpdate.Outcome outcome;
    }

    /** T39: commits a service's day-one baseline, its rules awaiting confirmation. */
    public BaselineRecorded recordBaseline(RepoRefDto repo, BaselineUpdate.Input input) {
        BaselineUpdate.Outcome[] outcome = {null};
        Optional<Committed> done = commit(repo, repo.getFullName() + " baseline", (index, read) -> {
            outcome[0] = BaselineUpdate.apply(index, input);
            return outcome[0].getChange();
        });
        return BaselineRecorded.builder().outcome(outcome[0]).url(done.map(c -> c.url).orElse(null))
                .message(done.map(c -> c.change.getMessage()).orElse(null)).build();
    }

    private RepoRefDto ledgerRef(RepoRefDto repo) {
        return RepoRefDto.builder().owner(ledgerRepo.substring(0, ledgerRepo.indexOf('/')))
                .name(ledgerRepo.substring(ledgerRepo.indexOf('/') + 1)).installationId(repo.getInstallationId()).build();
    }

    private interface ChangeMaker {
        /** The change for the ledger as it is, or null for none. */
        LedgerChangeDto make(String ledgerJson, java.util.function.Function<String, Optional<String>> read);
    }

    private static final class Committed {
        private final LedgerChangeDto change;
        private final String url;

        private Committed(LedgerChangeDto change, String url) {
            this.change = change;
            this.url = url;
        }
    }

    /** Reads the ledger, makes the change and commits it; if the ledger moved on meanwhile, does it again. */
    private Optional<Committed> commit(RepoRefDto repo, String where, ChangeMaker maker) {
        RepoRefDto ledger = ledgerRef(repo);
        for (int attempt = 1; ; attempt++) {
            String parent = github.resolveCommit(ledger, branch);
            String index = github.getFileContent(ledger, "ledger.json", parent).orElse(EMPTY_LEDGER);
            LedgerChangeDto change = maker.make(index, path -> github.getFileContent(ledger, path, parent));
            if (change == null) {
                return Optional.empty();
            }
            try {
                String sha = github.commitFiles(ledger, branch, parent, change.getFiles(), change.getMessage());
                log.info("{}: committed to {} as {} '{}' ({} files)", where, ledgerRepo, shortSha(sha), change.getMessage(),
                        change.getFiles().size());
                return Optional.of(new Committed(change, "https://github.com/" + ledgerRepo + "/commit/" + sha));
            } catch (GitHubApiException ex) {
                if (ex.getStatus() != 422 || attempt == ATTEMPTS) {
                    throw ex;
                }
                log.info("{}: the ledger moved on while committing (attempt {}), trying again", where, attempt);
            }
        }
    }

    /** What the reply adds about rules: new ones to confirm, and ones not recorded (T27). */
    static String notes(LedgerChangeDto change) {
        StringBuilder notes = new StringBuilder();
        if (!change.getConfirmedRules().isEmpty()) {
            notes.append("\n\nNew rules confirmed before the merge, now current: ")
                    .append(String.join(", ", change.getConfirmedRules().stream().map(k -> "`" + k + "`").toList())).append('.');
        }
        if (!change.getDroppedRules().isEmpty()) {
            notes.append("\n\nDropped before the merge: ")
                    .append(String.join(", ", change.getDroppedRules().stream().map(k -> "`" + k + "`").toList())).append('.');
        }
        if (!change.getAwaitingRules().isEmpty()) {
            notes.append("\n\nNew rules waiting for a tech lead to confirm them: ")
                    .append(String.join(", ", change.getAwaitingRules().stream().map(k -> "`" + k + "`").toList()))
                    .append(". Drift checks use them once confirmed: a reviewer comments `/gatemarshal confirm all`, ")
                    .append("`/gatemarshal confirm <rule key>` (add `as <rule in your words>` to reword it) or ")
                    .append("`/gatemarshal drop <rule key> <reason>`.");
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
