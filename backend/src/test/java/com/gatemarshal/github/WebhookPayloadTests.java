package com.gatemarshal.github;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Each getter reads the right field from real-shaped GitHub payloads, and missing fields are safe. */
class WebhookPayloadTests {

    @Test
    void pullRequestGetters() {
        WebhookPayload payload = Fixtures.payload("pull_request_closed_merged.json");
        assertThat(payload.getAction()).isEqualTo("closed");
        assertThat(payload.getRepoOwner()).isEqualTo("sudharsan-g");
        assertThat(payload.getRepoName()).isEqualTo("payment-service");
        assertThat(payload.getInstallationId()).isEqualTo(99887766L);
        assertThat(payload.getPullRequestNumber()).isEqualTo(7);
        assertThat(payload.getPullRequestBody()).isEqualTo("Implements PAY-118.");
        assertThat(payload.getHeadSha()).isEqualTo("abc123");
        assertThat(payload.getBaseRef()).isEqualTo("main");
        assertThat(payload.isMerged()).isTrue();
        assertThat(payload.isDraft()).isFalse();
        assertThat(payload.getMergeCommitSha()).isEqualTo("m3rg3d");
        assertThat(payload.getPullRequestAuthorLogin()).isEqualTo("dev-one");
        assertThat(payload.getSenderType()).isEqualTo("User");
    }

    @Test
    void commentGetters() {
        WebhookPayload payload = Fixtures.payload("issue_comment_command_bot.json");
        assertThat(payload.isCommentOnPullRequest()).isTrue();
        assertThat(payload.getIssueNumber()).isEqualTo(7);
        assertThat(payload.getCommentId()).isEqualTo(555L);
        assertThat(payload.getCommentBody()).isEqualTo("/gatemarshal accept looks fine");
        assertThat(payload.getCommentAuthorLogin()).isEqualTo("copilot-swe-agent[bot]");
        assertThat(payload.getCommentAuthorType()).isEqualTo("Bot");
        assertThat(Fixtures.payload("issue_comment_on_issue.json").isCommentOnPullRequest()).isFalse();
    }

    @Test
    void checkRunGetters() {
        WebhookPayload payload = Fixtures.payload("check_run_requested_action.json");
        assertThat(payload.getCheckRunId()).isEqualTo(4242L);
        assertThat(payload.getCheckRunAppId()).isEqualTo(6026569L);
        assertThat(payload.getCheckRunHeadSha()).isEqualTo("abc123");
        assertThat(payload.getRequestedActionIdentifier()).isEqualTo("accept");
        assertThat(payload.getCheckRunPullRequestNumbers()).containsExactly(7);
        assertThat(Fixtures.payload("check_run_rerequested.json").getRequestedActionIdentifier()).isNull();
    }

    @Test
    void missingFieldsAreNullOrZero() {
        WebhookPayload ping = Fixtures.payload("ping.json");
        assertThat(ping.getAction()).isNull();
        assertThat(ping.getPullRequestNumber()).isZero();
        assertThat(ping.getHeadSha()).isNull();
        assertThat(ping.isMerged()).isFalse();
        assertThat(ping.getCheckRunPullRequestNumbers()).isEmpty();
    }
}
