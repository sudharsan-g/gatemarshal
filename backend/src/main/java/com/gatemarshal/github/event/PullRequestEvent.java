package com.gatemarshal.github.event;

/** The parts of a {@code pull_request} webhook GateMarshal uses. */
public record PullRequestEvent(
        String deliveryId,
        String action,
        RepoRef repo,
        int number,
        String title,
        String body,
        String headRef,
        String headSha,
        String baseRef,
        boolean draft,
        boolean merged,
        String mergeCommitSha,
        Actor author,
        Actor sender) {
}
