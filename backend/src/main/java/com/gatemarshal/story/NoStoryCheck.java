package com.gatemarshal.story;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;

/**
 * The check posted when a PR names no story. GateMarshal cannot compare code with intent, so it
 * either blocks the merge (failure) or, for bots and the no-story label, lets it through (neutral).
 * Either way it tells the author how to link a story.
 */
public final class NoStoryCheck {

    public static final String CHECK_NAME = "GateMarshal";

    private NoStoryCheck() {
    }

    public static CheckRunRequestDto request(String headSha, Set<String> projectKeys, NoStoryDecision decision) {
        String example = projectKeys.isEmpty() ? "PAY" : new TreeSet<>(projectKeys).first();
        String accepted = projectKeys.isEmpty()
                ? "any tracker key such as `" + example + "-118`"
                : "a key starting with " + String.join(", ", new TreeSet<>(projectKeys).stream().map(k -> "`" + k + "-`").toList());
        String howToLink = "Add the story key to the **PR title** (preferred), the branch name or the description. "
                + "Editing the title re-runs the check. GateMarshal looks for " + accepted + ".\n\n"
                + "Examples:\n"
                + "- Title: `" + example + "-118: Limit payment retries to 3`\n"
                + "- Branch: `story/" + example.toLowerCase(Locale.ROOT) + "-118-retry-limit`";

        String title;
        String opening;
        String closing;
        switch (decision) {
            case BLOCK -> {
                title = "Story key missing";
                opening = "GateMarshal checks every PR against the story it implements, and this PR does not name one, "
                        + "so it cannot be merged yet.";
                closing = "If this PR really has no story (a dependency bump, a typo fix), someone with write access can "
                        + "add the `" + StoryPolicy.NO_STORY_LABEL + "` label to let it through.";
            }
            case BOT_AUTHOR -> {
                title = "No story linked (bot PR)";
                opening = "This PR names no story. It was opened by a bot, so GateMarshal does not block it.";
                closing = "If it changes business logic, link a story so GateMarshal can check it.";
            }
            case NO_STORY_LABEL -> {
                title = "No story linked (" + StoryPolicy.NO_STORY_LABEL + " label)";
                opening = "This PR names no story and carries the `" + StoryPolicy.NO_STORY_LABEL
                        + "` label, so GateMarshal does not block it.";
                closing = "Remove the label to make the story key required again.";
            }
            default -> {
                title = "No story linked";
                opening = "GateMarshal checks a PR against the story it implements, and this PR does not name one.";
                closing = "This neutral result does not block the merge.";
            }
        }
        return CheckRunRequestDto.builder()
                .name(CHECK_NAME)
                .headSha(headSha)
                .status(CheckRunStatus.COMPLETED)
                .conclusion(decision.isBlocking() ? CheckRunConclusion.FAILURE : CheckRunConclusion.NEUTRAL)
                .title(title)
                .summary(opening + "\n\n" + howToLink + "\n\n" + closing)
                .build();
    }
}
