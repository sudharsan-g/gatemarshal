package com.gatemarshal.github;

import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;

/** Builds GateMarshal's event DTOs from a webhook payload. */
@Component
public class WebhookEventMapper {

    public PullRequestEventDto toPullRequestEvent(String deliveryId, WebhookPayload payload) {
        return PullRequestEventDto.builder()
                .deliveryId(deliveryId)
                .action(payload.getAction())
                .repo(toRepo(payload))
                .number(payload.getPullRequestNumber())
                .title(payload.getPullRequestTitle())
                .body(payload.getPullRequestBody())
                .headRef(payload.getHeadRef())
                .headSha(payload.getHeadSha())
                .baseRef(payload.getBaseRef())
                .draft(payload.isDraft())
                .merged(payload.isMerged())
                .mergeCommitSha(payload.getMergeCommitSha())
                .author(ActorDto.builder()
                        .login(payload.getPullRequestAuthorLogin())
                        .type(payload.getPullRequestAuthorType())
                        .build())
                .labels(payload.getPullRequestLabels())
                .changedLabel(payload.getChangedLabelName())
                .editedFields(payload.getEditedFields())
                .sender(toSender(payload))
                .build();
    }

    public PullRequestCommentEventDto toPullRequestCommentEvent(String deliveryId, WebhookPayload payload) {
        return PullRequestCommentEventDto.builder()
                .deliveryId(deliveryId)
                .repo(toRepo(payload))
                .pullRequestNumber(payload.getIssueNumber())
                .commentId(payload.getCommentId())
                .body(payload.getCommentBody())
                .commenter(ActorDto.builder()
                        .login(payload.getCommentAuthorLogin())
                        .type(payload.getCommentAuthorType())
                        .build())
                .build();
    }

    public CheckRunActionEventDto toCheckRunActionEvent(String deliveryId, WebhookPayload payload) {
        return CheckRunActionEventDto.builder()
                .deliveryId(deliveryId)
                .action(payload.getAction())
                .repo(toRepo(payload))
                .checkRunId(payload.getCheckRunId())
                .headSha(payload.getCheckRunHeadSha())
                .actionIdentifier(payload.getRequestedActionIdentifier())
                .pullRequestNumbers(payload.getCheckRunPullRequestNumbers())
                .sender(toSender(payload))
                .build();
    }

    /** "Re-run all checks" on a commit: the same as Re-run on our check (T42). */
    public CheckRunActionEventDto toCheckSuiteRerunEvent(String deliveryId, WebhookPayload payload) {
        return CheckRunActionEventDto.builder()
                .deliveryId(deliveryId)
                .action(payload.getAction())
                .repo(toRepo(payload))
                .headSha(payload.getCheckSuiteHeadSha())
                .pullRequestNumbers(payload.getCheckSuitePullRequestNumbers())
                .sender(toSender(payload))
                .build();
    }

    private RepoRefDto toRepo(WebhookPayload payload) {
        return RepoRefDto.builder()
                .owner(payload.getRepoOwner())
                .name(payload.getRepoName())
                .installationId(payload.getInstallationId())
                .build();
    }

    private ActorDto toSender(WebhookPayload payload) {
        return ActorDto.builder()
                .login(payload.getSenderLogin())
                .type(payload.getSenderType())
                .build();
    }
}
