package com.gatemarshal.drift;

import java.util.Optional;

import org.springframework.stereotype.Component;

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
import com.gatemarshal.github.handler.GateMarshalEventHandler;
import com.gatemarshal.story.StoryIdExtractor;
import com.gatemarshal.story.StoryPolicy;
import com.gatemarshal.story.StoryReferenceDto;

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

    public DriftCheckHandler(GitHubClient github, GitHubAppJwtFactory appCredentials, StoryIdExtractor storyIds,
            StoryPolicy storyPolicy, DriftChecker checker, BaseBranchPolicy baseBranches) {
        this.github = github;
        this.appCredentials = appCredentials;
        this.storyIds = storyIds;
        this.storyPolicy = storyPolicy;
        this.checker = checker;
        this.baseBranches = baseBranches;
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
                return;
            }
            runDriftCheck(pr, story, check.getId());
        } catch (RuntimeException e) {
            log.error("Drift check on {} failed", where, e);
            completeAsCouldNotCheck(pr, check.getId(), e);
        }
    }

    private void runDriftCheck(PullRequestEventDto pr, StoryReferenceDto story, long checkRunId) {
        String where = pr.getRepo().getFullName() + "#" + pr.getNumber();
        Optional<DriftResult> result = checker.check(DriftCheckRequestDto.builder()
                .repo(pr.getRepo())
                .pullRequestNumber(pr.getNumber())
                .title(pr.getTitle())
                .body(pr.getBody())
                .baseRef(pr.getBaseRef())
                .headRef(pr.getHeadRef())
                .headSha(pr.getHeadSha())
                .storyKey(story.getStoryKey())
                .build());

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

        DriftReport.Context ctx = DriftReport.Context.builder()
                .repo(pr.getRepo())
                .pullRequestNumber(pr.getNumber())
                .headSha(pr.getHeadSha())
                .storyKey(story.getStoryKey())
                .checkerDescription(checker.getDescription())
                .ambiguousNote(story.isAmbiguous()
                        ? "Several story keys found " + story.getAllKeys() + "; checked " + story.getStoryKey() + "."
                        : null)
                .build();
        CheckRunRequestDto completed = DriftReport.checkRun(result.get(), ctx);
        github.updateCheckRun(pr.getRepo(), checkRunId, completed);
        github.upsertPullRequestComment(pr.getRepo(), pr.getNumber(), DriftReport.comment(result.get(), ctx));
        log.info("{}: {} against {}, posted {} '{}' and the PR comment", where, result.get().getVerdict(),
                story.getStoryKey(), completed.getConclusion().apiValue(), completed.getTitle());
    }

    private void completeAsCouldNotCheck(PullRequestEventDto pr, long checkRunId, RuntimeException cause) {
        try {
            github.updateCheckRun(pr.getRepo(), checkRunId, CheckRunRequestDto.builder()
                    .status(CheckRunStatus.COMPLETED)
                    .conclusion(CheckRunConclusion.NEUTRAL)
                    .title("GateMarshal could not finish the check")
                    .summary("Something went wrong while checking this PR (" + cause.getClass().getSimpleName()
                            + "). Use **Re-run** on this check to try again. This neutral result does not block the merge.")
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
        log.info("Would record merge of {}#{} ({}) in the ledger",
                e.getRepo().getFullName(), e.getNumber(), e.getMergeCommitSha());
    }

    @Override
    public void onCommand(PullRequestCommentEventDto e) {
        log.info("Command on {}#{} by {}: {}",
                e.getRepo().getFullName(), e.getPullRequestNumber(), e.getCommenter().getLogin(), e.getBody());
    }

    @Override
    public void onCheckRunAction(CheckRunActionEventDto e) {
        log.info("Check run {} action '{}' by {} on {}",
                e.getCheckRunId(), e.getActionIdentifier(), e.getSender().getLogin(), e.getRepo().getFullName());
    }
}
