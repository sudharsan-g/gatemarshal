package com.gatemarshal.drift;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.gatemarshal.audit.AuditEventDto;
import com.gatemarshal.audit.AuditEventType;
import com.gatemarshal.audit.AuditLog;
import com.gatemarshal.audit.CheckRunRecordDto;
import com.gatemarshal.claude.DriftPrompt;
import com.gatemarshal.approval.ApprovalService;
import com.gatemarshal.baseline.BaselineService;
import com.gatemarshal.ledger.LedgerWriter;
import com.gatemarshal.github.api.GitHubAppJwtFactory;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunDto;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.github.handler.GateMarshalEventHandler;
import com.gatemarshal.story.StoryIdExtractor;
import com.gatemarshal.story.StoryPolicy;
import com.gatemarshal.claude.ClaudeException;
import com.gatemarshal.claude.ClaudeSignInException;
import com.gatemarshal.claude.ClaudeTimeoutException;
import com.gatemarshal.context.ContextBuilder;
import com.gatemarshal.context.DriftContextDto;
import com.gatemarshal.story.StoryReferenceDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.StoryNotFoundCheck;
import com.gatemarshal.tracker.TrackerClient;
import com.gatemarshal.tracker.TrackerException;

import lombok.extern.slf4j.Slf4j;

/**
 * The drift-check flow (T18): PR event → story key → drift check → GateMarshal check run and one PR
 * comment. The check is created as "in progress" first and always completed, so it never hangs.
 * Without GitHub App credentials it only logs what it would post.
 */
@Slf4j
@Component
public class DriftCheckHandler implements GateMarshalEventHandler {

    private final GitHubClient github;
    private final GitHubAppJwtFactory appCredentials;
    private final StoryIdExtractor storyIds;
    private final StoryPolicy storyPolicy;
    private final DriftChecker checker;
    private final BaseBranchPolicy baseBranches;
    private final TrackerClient tracker;
    private final ContextBuilder contextBuilder;
    private final DriftStateCodec stateCodec;
    private final ApprovalService approvals;
    private final LedgerWriter ledgerWriter;
    private final AuditLog audit;
    private final DriftPrompt prompt;
    private final BaselineService baseline;
    private final java.util.concurrent.ConcurrentHashMap<String, Boolean> inFlight = new java.util.concurrent.ConcurrentHashMap<>();

    public DriftCheckHandler(GitHubClient github, GitHubAppJwtFactory appCredentials, StoryIdExtractor storyIds,
            StoryPolicy storyPolicy, DriftChecker checker, BaseBranchPolicy baseBranches, TrackerClient tracker,
            ContextBuilder contextBuilder, DriftStateCodec stateCodec, ApprovalService approvals,
            LedgerWriter ledgerWriter, AuditLog audit, DriftPrompt prompt, BaselineService baseline) {
        this.github = github;
        this.appCredentials = appCredentials;
        this.storyIds = storyIds;
        this.storyPolicy = storyPolicy;
        this.checker = checker;
        this.baseBranches = baseBranches;
        this.tracker = tracker;
        this.contextBuilder = contextBuilder;
        this.stateCodec = stateCodec;
        this.approvals = approvals;
        this.ledgerWriter = ledgerWriter;
        this.audit = audit;
        this.prompt = prompt;
        this.baseline = baseline;
    }

    /**
     * Saves the run with the prompt as Claude got it (T41) and returns its id. Saving never fails
     * the check: a problem building the prompt text leaves it out.
     */
    private String saveRun(PullRequestEventDto pr, String storyKey, DriftCheckRequestDto request, DriftResult answer,
            DriftResult posted, String error) {
        String system = null;
        String user = null;
        try {
            system = prompt.getSystem();
            user = prompt.user(request);
        } catch (RuntimeException e) {
            log.warn("Could not rebuild the prompt for the audit log: {}", e.getMessage());
        }
        return audit.saveRun(CheckRunRecordDto.builder().repo(pr.getRepo().getFullName()).pullRequest(pr.getNumber())
                .storyKey(storyKey).headSha(pr.getHeadSha()).engine(checker.getDescription()).system(system).user(user)
                .answer(answer == null ? null : answer.getRoot()).posted(posted == null ? null : posted.getRoot())
                .error(error).build());
    }

    /** An audit event for this PR, to fill in and record (T41). */
    private static AuditEventDto.AuditEventDtoBuilder event(AuditEventType type, PullRequestEventDto pr, String storyKey) {
        return AuditEventDto.builder().type(type).repo(pr.getRepo().getFullName()).pullRequest(pr.getNumber())
                .storyKey(storyKey).headSha(pr.getHeadSha());
    }

    @Override
    public void onPullRequestUpdated(PullRequestEventDto pr) {
        String where = pr.getRepo().getFullName() + "#" + pr.getNumber();
        if (pr.isDraft()) {
            log.info("Skipping draft {}: it is checked when marked ready for review", where);
            return;
        }
        if (baseBranches.isIgnored(pr.getBaseRef())) {
            log.info("Skipping {}: base branch '{}' is not checked by GateMarshal", where, pr.getBaseRef());
            return;
        }
        StoryReferenceDto story = storyIds.extract(pr);
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: would check {} at {} ({})", where, pr.getHeadSha(),
                    story.isFound() ? "story " + story.getStoryKey() : "no story key");
            return;
        }

        // One check per commit at a time: events that arrive together (opened and edited, a
        // redelivery) would otherwise ask Claude twice and race for the comment (T42).
        String running = where + "@" + pr.getHeadSha() + "@" + (story.isFound() ? story.getStoryKey() : "");
        if (inFlight.putIfAbsent(running, Boolean.TRUE) != null) {
            log.info("{}: a check of {} is already running, {} event not checked again", where, shortSha(pr.getHeadSha()),
                    pr.getAction());
            return;
        }
        try {
            checkPullRequest(pr, story, where);
        } finally {
            inFlight.remove(running);
        }
    }

    private void checkPullRequest(PullRequestEventDto pr, StoryReferenceDto story, String where) {
        CheckRunDto check;
        try {
            check = github.createCheckRun(pr.getRepo(), CheckRunRequestDto.builder()
                    .name(DriftReport.CHECK_NAME)
                    .headSha(pr.getHeadSha())
                    .externalId(pr.getDeliveryId())
                    .status(CheckRunStatus.IN_PROGRESS)
                    .title(story.isFound() ? "Checking against " + story.getStoryKey() : "Looking for the story")
                    .summary(story.isFound()
                            ? "GateMarshal is comparing this PR with " + story.getStoryKey() + "."
                            : "GateMarshal is looking for the story this PR implements.")
                    .build());
        } catch (RuntimeException e) {
            log.error("Could not create the GateMarshal check on {}: {}", where, e.getMessage());
            return;
        }

        try {
            if (!story.isFound()) {
                CheckRunRequestDto noStory = storyPolicy.noStoryCheck(pr).toBuilder().name(null).headSha(null).build();
                github.updateCheckRun(pr.getRepo(), check.getId(), noStory);
                log.info("{}: no story key, posted {} '{}'", where, noStory.getConclusion().apiValue(), noStory.getTitle());
                audit.record(event(AuditEventType.CHECK, pr, null).outcome(DriftResult.NO_STORY).summary(noStory.getTitle()).build());
                return;
            }
            StoryDto tracked = null;
            if (tracker.isConfigured()) {
                Optional<StoryDto> found = tracker.findStory(story.getStoryKey());
                if (found.isEmpty()) {
                    CheckRunRequestDto notFound = StoryNotFoundCheck.request(story.getStoryKey(), tracker.getDescription());
                    github.updateCheckRun(pr.getRepo(), check.getId(), notFound);
                    log.info("{}: story {} not found in {}, posted failure '{}'", where, story.getStoryKey(),
                            tracker.getDescription(), notFound.getTitle());
                    audit.record(event(AuditEventType.CHECK, pr, story.getStoryKey()).outcome("story_not_found")
                            .summary(notFound.getTitle()).build());
                    return;
                }
                tracked = found.get();
                log.info("{}: story {} '{}' ({}, {}{})", where, tracked.getKey(), tracked.getSummary(), tracked.getStatus(),
                        tracked.getSprintName() == null ? "no sprint" : tracked.getSprintName(),
                        tracked.getEpicKey() == null ? "" : ", epic " + tracked.getEpicKey() + " with "
                                + tracked.getSiblings().size() + " other stories");
            }
            runDriftCheck(pr, story, tracked, check.getId());
        } catch (TrackerException e) {
            log.error("Could not read story {} for {}: {}", story.getStoryKey(), where, e.getMessage());
            completeAsCouldNotCheck(pr, story.getStoryKey(), check.getId(), "GateMarshal could not read " + story.getStoryKey(),
                    "GateMarshal could not read story " + story.getStoryKey() + " from " + tracker.getDescription()
                            + " (" + (e.getStatus() == 0 ? "no answer" : "HTTP " + e.getStatus()) + ").");
        } catch (ClaudeSignInException e) {
            log.error("Claude could not check {}: {}", where, e.getMessage());
            completeAsCouldNotCheck(pr, story.getStoryKey(), check.getId(), "GateMarshal could not sign in to Claude",
                    "The Claude Code sign-in on the GateMarshal machine has expired, so " + story.getStoryKey()
                            + " was not checked. Sign in again with `claude` and `/login`.");
        } catch (ClaudeTimeoutException e) {
            log.error("Claude timed out on {}: {}", where, e.getMessage());
            completeAsCouldNotCheck(pr, story.getStoryKey(), check.getId(), "Claude took too long to check " + story.getStoryKey(),
                    "Claude did not answer within " + e.getTimeoutSeconds() + " seconds, so " + story.getStoryKey()
                            + " was not checked. A smaller PR checks faster; GATEMARSHAL_CLAUDE_TIMEOUT_SECONDS raises the limit.");
        } catch (ClaudeException e) {
            log.error("Claude could not check {}: {}", where, e.getMessage());
            completeAsCouldNotCheck(pr, story.getStoryKey(), check.getId(), "GateMarshal could not get an answer from Claude",
                    "Claude did not return a usable drift check for " + story.getStoryKey() + ".");
        } catch (RuntimeException e) {
            log.error("Drift check on {} failed", where, e);
            completeAsCouldNotCheck(pr, story.getStoryKey(), check.getId(), "GateMarshal could not finish the check",
                    "Something went wrong while checking this PR (" + e.getClass().getSimpleName() + ").");
        }
    }

    private void runDriftCheck(PullRequestEventDto pr, StoryReferenceDto story, StoryDto tracked, long checkRunId) {
        String where = pr.getRepo().getFullName() + "#" + pr.getNumber();
        DriftContextDto context = null;
        if (checker.needsContext()) {
            context = contextBuilder.build(pr.getRepo(), pr.getNumber(), pr.getHeadSha(), storyText(pr, tracked));
        }
        DriftCheckRequestDto request = DriftCheckRequestDto.builder()
                .repo(pr.getRepo())
                .pullRequestNumber(pr.getNumber())
                .title(pr.getTitle())
                .body(pr.getBody())
                .baseRef(pr.getBaseRef())
                .headRef(pr.getHeadRef())
                .headSha(pr.getHeadSha())
                .storyKey(story.getStoryKey())
                .story(tracked)
                .diff(context == null ? null : context.getDiff())
                .changedFiles(context == null ? null : context.getChangedFiles())
                .ledgerRules(context == null ? null : context.getLedgerRules())
                .build();
        Optional<DriftResult> result;
        try {
            result = checker.check(request);
        } catch (RuntimeException e) {
            // The prompt of a failed run is kept too, so the team can see what Claude was asked (T41).
            saveRun(pr, story.getStoryKey(), request, null, null, e.getClass().getSimpleName() + ": " + e.getMessage());
            throw e;
        }

        if (result.isEmpty()) {
            github.updateCheckRun(pr.getRepo(), checkRunId, CheckRunRequestDto.builder()
                    .status(CheckRunStatus.COMPLETED)
                    .conclusion(CheckRunConclusion.NEUTRAL)
                    .title("No drift check for " + story.getStoryKey() + " yet")
                    .summary("GateMarshal found story " + story.getStoryKey() + " but has no result for it: it is using "
                            + checker.getDescription() + ". This neutral result does not block the merge.")
                    .build());
            log.info("{}: no result for story {} from {}", where, story.getStoryKey(), checker.getDescription());
            return;
        }

        DriftResult checked = result.get();
        if (context != null) {
            EvidenceGuard.Outcome guarded = EvidenceGuard.apply(checked, guardSources(pr, tracked, context));
            checked = guarded.getResult();
            log.info("{}: {}", where, guarded.getSummary());
        }

        // Accepts from the previous check carry over to the same drifts in this one (T24).
        Optional<DriftCheckState> previous = previousState(pr);
        List<DriftCheckState.Acceptance> carried = AcceptCarryOver.carry(previous.orElse(null), story.getStoryKey(), checked);
        if (previous.isPresent() && !previous.get().getAcceptances().isEmpty()) {
            log.info("{}: {} of {} accepted drifts carried over from {}", where, carried.size(),
                    previous.get().getAcceptances().size(), shortSha(previous.get().getHeadSha()));
        }

        // Rules new to the ledger wait for a reviewer's confirm or drop before the merge (T30).
        List<String> newRules = context == null ? List.of()
                : com.gatemarshal.ledger.RuleMatcher.newRules(checked.getRules(), context.getLedgerIndex(), pr.getRepo().getName());
        List<DriftCheckState.RuleDecision> decisions = AcceptCarryOver.carryDecisions(previous.orElse(null),
                story.getStoryKey(), checked, newRules);
        if (!newRules.isEmpty()) {
            log.info("{}: {} new rules for the ledger {}, {} decided", where, newRules.size(), newRules, decisions.size());
        }

        // A drift on a rule an earlier story set names that story (T28).
        List<DriftCheckState.LedgerOrigin> origins = context == null ? List.of()
                : com.gatemarshal.ledger.RuleMatcher.origins(checked.getDrifts(), context.getLedgerIndex(), story.getStoryKey(),
                        pr.getRepo().getName());
        // A rule set by another story of the same epic is a sibling's (T29).
        origins = DriftCheckState.LedgerOrigin.markSiblings(origins, tracked);
        // A rule this PR adds to the ledger was set by no earlier story.
        origins = origins.stream().filter(o -> !newRules.contains(o.getRuleKey())).toList();
        if (!origins.isEmpty()) {
            log.info("{}: drifts on earlier ledger rules {}", where,
                    origins.stream().map(o -> o.getRuleKey() + " (" + o.getStoryKey() + ")").toList());
        }

        // The comment keeps this result and its check run, so a reviewer can accept drifts later (T23).
        DriftCheckState state = DriftCheckState.builder()
                .headSha(pr.getHeadSha())
                .storyKey(story.getStoryKey())
                .checkRunId(checkRunId)
                .checkerDescription(checker.getDescription())
                .contextNote(context == null ? null : context.reviewerNote())
                .ambiguousNote(story.isAmbiguous()
                        ? "Several story keys found " + story.getAllKeys() + "; checked " + story.getStoryKey() + "."
                        : null)
                .result(checked)
                .acceptances(carried)
                .fixedDrifts(AcceptCarryOver.fixed(previous.orElse(null), story.getStoryKey(), checked))
                .newRules(newRules)
                .ruleDecisions(decisions)
                .ledgerOrigins(origins)
                .build();
        CheckRunRequestDto completed = DriftReport.checkRun(state, pr.getRepo(), pr.getNumber());
        github.updateCheckRun(pr.getRepo(), checkRunId, completed);
        String headNow = currentHead(pr);
        if (headNow != null && !headNow.equals(pr.getHeadSha())) {
            // A newer push came in while Claude was answering: the check run stays on its own commit,
            // but the PR comment is left to the newer check, so it never shows an older result (T42).
            String runId = saveRun(pr, story.getStoryKey(), request, result.get(), checked, null);
            log.info("{}: {} finished after {} was pushed; check run updated, PR comment left to the newer check", where,
                    shortSha(pr.getHeadSha()), shortSha(headNow));
            audit.record(event(AuditEventType.CHECK, pr, story.getStoryKey()).outcome(checked.getVerdict()).runId(runId)
                    .summary(completed.getTitle() + " (superseded by " + shortSha(headNow) + ", comment not updated)").build());
            return;
        }
        github.upsertPullRequestComment(pr.getRepo(), pr.getNumber(), stateCodec.commentBody(state, pr.getRepo(), pr.getNumber()));
        log.info("{}: {} against {}, posted {} '{}' and the PR comment", where, checked.getVerdict(),
                story.getStoryKey(), completed.getConclusion().apiValue(), completed.getTitle());
        String runId = saveRun(pr, story.getStoryKey(), request, result.get(), checked, null);
        audit.record(event(AuditEventType.CHECK, pr, story.getStoryKey()).outcome(checked.getVerdict()).runId(runId)
                .summary(completed.getTitle() + " (" + checker.getDescription() + ")").build());
    }

    /** What the guardrail checks Claude's quotes and code against: the story, the ledger rules sent, the head commit. */
    /** The state in GateMarshal's current comment on the PR, if it has a readable one. */
    private Optional<DriftCheckState> previousState(PullRequestEventDto pr) {
        try {
            return github.getGateMarshalComment(pr.getRepo(), pr.getNumber()).flatMap(c -> stateCodec.read(c.getBody()));
        } catch (RuntimeException e) {
            log.warn("{}#{}: could not read the previous GateMarshal comment, no accepts carried over: {}",
                    pr.getRepo().getFullName(), pr.getNumber(), e.getMessage());
            return Optional.empty();
        }
    }

    /** The PR's head commit now, or null when GitHub can't say. */
    private String currentHead(PullRequestEventDto pr) {
        try {
            PullRequestDto now = github.getPullRequest(pr.getRepo(), pr.getNumber());
            return now == null ? null : now.getHeadSha();
        } catch (RuntimeException e) {
            log.warn("{}#{}: could not read the PR's head commit: {}", pr.getRepo().getFullName(), pr.getNumber(), e.getMessage());
            return null;
        }
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }

    private EvidenceGuard.Sources guardSources(PullRequestEventDto pr, StoryDto story, DriftContextDto context) {
        java.util.Map<String, Optional<String>> fetched = new java.util.HashMap<>();
        return EvidenceGuard.sources(story, context, path -> fetched.computeIfAbsent(path, p -> {
            try {
                return github.getFileContent(pr.getRepo(), p, pr.getHeadSha());
            } catch (RuntimeException e) {
                log.warn("Guardrail could not read {} at {}: {}", p, pr.getHeadSha(), e.getMessage());
                return Optional.empty();
            }
        }));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Text used to pick ledger rules for a big service: the story and the PR title. */
    private static String storyText(PullRequestEventDto pr, StoryDto story) {
        StringBuilder text = new StringBuilder(pr.getTitle() == null ? "" : pr.getTitle());
        if (story != null) {
            text.append('\n').append(story.getSummary()).append('\n').append(story.getDescription())
                    .append('\n').append(story.getPlan() == null ? "" : story.getPlan());
        }
        return text.toString();
    }

    private void completeAsCouldNotCheck(PullRequestEventDto pr, String storyKey, long checkRunId, String title, String reason) {
        audit.record(event(AuditEventType.CHECK_FAILED, pr, storyKey).outcome("neutral").summary(title).reason(reason).build());
        try {
            github.updateCheckRun(pr.getRepo(), checkRunId, CheckRunRequestDto.builder()
                    .status(CheckRunStatus.COMPLETED)
                    .conclusion(CheckRunConclusion.NEUTRAL)
                    .title(title)
                    .summary(reason + " Use **Re-run** on this check to try again. This neutral result does not block the merge.")
                    .build());
        } catch (RuntimeException e) {
            log.error("Could not complete check run {} on {}#{}: {}", checkRunId, pr.getRepo().getFullName(),
                    pr.getNumber(), e.getMessage());
        }
    }

    /** "Re-run" on our check: load the PR as it is now and run the same flow. */
    @Override
    public void onRecheckRequested(CheckRunActionEventDto e) {
        if (e.getPullRequestNumbers().isEmpty()) {
            log.info("Re-run requested by {} for {} at {}, but the check is not linked to a PR",
                    e.getSender().getLogin(), e.getRepo().getFullName(), e.getHeadSha());
            return;
        }
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: would re-check {}#{}", e.getRepo().getFullName(), e.getPullRequestNumbers().get(0));
            return;
        }
        PullRequestDto now = github.getPullRequest(e.getRepo(), e.getPullRequestNumbers().get(0));
        log.info("Re-run requested by {} for {}#{}", e.getSender().getLogin(), e.getRepo().getFullName(), now.getNumber());
        audit.record(AuditEventDto.builder().type(AuditEventType.RERUN).repo(e.getRepo().getFullName())
                .pullRequest(now.getNumber()).headSha(now.getHeadSha()).actor(e.getSender().getLogin())
                .summary("Re-run requested").build());
        onPullRequestUpdated(PullRequestEventDto.builder()
                .deliveryId(e.getDeliveryId())
                .action("rerequested")
                .repo(e.getRepo())
                .number(now.getNumber())
                .title(now.getTitle())
                .body(now.getBody())
                .headRef(now.getHeadRef())
                .headSha(now.getHeadSha())
                .baseRef(now.getBaseRef())
                .draft(now.isDraft())
                .author(ActorDto.builder().login(now.getAuthorLogin()).type(now.getAuthorType()).build())
                .labels(now.getLabels())
                .sender(e.getSender())
                .build());
    }

    @Override
    public void onPullRequestMerged(PullRequestEventDto e) {
        log.info("Merged: {}#{} as {}", e.getRepo().getFullName(), e.getNumber(), e.getMergeCommitSha());
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: merge not recorded in the ledger");
            return;
        }
        ledgerWriter.onMerged(e);
    }

    @Override
    public void onCommand(PullRequestCommentEventDto e) {
        log.info("Command on {}#{} by {}: {}",
                e.getRepo().getFullName(), e.getPullRequestNumber(), e.getCommenter().getLogin(), e.getBody());
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: command not handled");
            return;
        }
        approvals.onCommand(e);
    }

    @Override
    public void onIssueCommand(PullRequestCommentEventDto e) {
        log.info("Command on issue {}#{} by {}: {}",
                e.getRepo().getFullName(), e.getPullRequestNumber(), e.getCommenter().getLogin(), e.getBody());
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: command not handled");
            return;
        }
        baseline.onIssueCommand(e);
    }

    @Override
    public void onRepositoriesInstalled(List<RepoRefDto> repos) {
        if (!appCredentials.isConfigured()) {
            log.info("GitHub App not configured: no baseline read");
            return;
        }
        baseline.onRepositoriesInstalled(repos);
    }

    @Override
    public void onCheckRunAction(CheckRunActionEventDto e) {
        log.info("Check run {} action '{}' by {} on {}",
                e.getCheckRunId(), e.getActionIdentifier(), e.getSender().getLogin(), e.getRepo().getFullName());
        if (ApprovalService.ACCEPT_ACTION.equals(e.getActionIdentifier()) && appCredentials.isConfigured()) {
            approvals.onAcceptButton(e);
        }
    }
}
