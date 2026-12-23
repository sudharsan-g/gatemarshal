package com.gatemarshal.github.event;

/** A new comment on a pull request ({@code issue_comment} on an issue that is a PR). */
public record PullRequestCommentEvent(
        String deliveryId,
        RepoRef repo,
        int pullRequestNumber,
        long commentId,
        String body,
        Actor commenter) {
}
