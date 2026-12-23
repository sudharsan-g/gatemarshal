package com.gatemarshal.github.event;

import java.util.List;

/**
 * A user acted on a GateMarshal check run: clicked one of its buttons ({@code requested_action},
 * e.g. "accept") or clicked "Re-run" ({@code rerequested}, where {@code actionIdentifier} is null).
 */
public record CheckRunActionEvent(
        String deliveryId,
        String action,
        RepoRef repo,
        long checkRunId,
        String headSha,
        String actionIdentifier,
        List<Integer> pullRequestNumbers,
        Actor sender) {
}
