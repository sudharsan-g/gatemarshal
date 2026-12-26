package com.gatemarshal.approval;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.gatemarshal.github.dto.ActorDto;

/**
 * Who may accept a drift: a person (not a bot or AI agent), not the PR's author, and listed in
 * {@code .gatemarshal.yml}. GitHub's own "Approve" review has no part in it.
 */
public final class ApprovalPolicy {

    /** AI agents that act through ordinary-looking accounts; bots are caught by their account type. */
    private static final Set<String> AI_AGENTS = Set.of("copilot", "github-copilot", "claude", "claude-code",
            "devin-ai-integration", "coderabbitai");

    private ApprovalPolicy() {
    }

    /** Why this person may not accept, or empty if they may. */
    public static Optional<String> refusal(ActorDto who, String pullRequestAuthor, ReviewerConfig config) {
        String login = who.getLogin();
        if (who.isBot() || (login != null && AI_AGENTS.contains(login.toLowerCase(Locale.ROOT)))) {
            return Optional.of("GateMarshal does not take approvals from bots or AI agents.");
        }
        if (login != null && login.equalsIgnoreCase(pullRequestAuthor)) {
            return Optional.of("@" + login + ", you opened this PR, so you can't accept its drifts."
                    + (config.getReviewers().isEmpty() ? "" : " A reviewer can: " + config.mentions() + "."));
        }
        if (config.getProblem() != null) {
            return Optional.of("Nobody can accept drifts here until `" + ReviewerConfig.FILE + "` is fixed: "
                    + config.getProblem() + ".");
        }
        if (config.getReviewers().isEmpty()) {
            return Optional.of("Nobody can accept drifts in this repo yet. List the reviewers in `" + ReviewerConfig.FILE
                    + "` on the base branch:\n\n```yaml\nreviewers:\n  - github-login\n```");
        }
        if (!config.isReviewer(login)) {
            return Optional.of("@" + login + ", only the reviewers in `" + ReviewerConfig.FILE + "` can accept drifts: "
                    + config.mentions() + ".");
        }
        return Optional.empty();
    }
}
