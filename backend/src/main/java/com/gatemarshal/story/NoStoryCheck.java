package com.gatemarshal.story;

import java.util.Set;
import java.util.TreeSet;

import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;

/**
 * The neutral check posted when a PR names no story: GateMarshal cannot compare code with intent,
 * so it neither passes nor blocks, and tells the author how to link one.
 */
public final class NoStoryCheck {

    public static final String CHECK_NAME = "GateMarshal";

    private NoStoryCheck() {
    }

    public static CheckRunRequestDto request(String headSha, Set<String> projectKeys) {
        String example = projectKeys.isEmpty() ? "PAY" : new TreeSet<>(projectKeys).first();
        String accepted = projectKeys.isEmpty()
                ? "any tracker key such as `" + example + "-118`"
                : "a key starting with " + String.join(", ", new TreeSet<>(projectKeys).stream().map(k -> "`" + k + "-`").toList());
        String summary = "GateMarshal checks a PR against the story it implements, and this PR does not name one.\n\n"
                + "Add the story key to the **PR title** (preferred), the branch name or the description, then push "
                + "or edit the title to re-run the check. It looks for " + accepted + ".\n\n"
                + "Examples:\n"
                + "- Title: `" + example + "-118: Limit payment retries to 3`\n"
                + "- Branch: `story/" + example.toLowerCase(java.util.Locale.ROOT) + "-118-retry-limit`\n\n"
                + "If this PR really has no story (a dependency bump, a typo fix), this neutral result does not block the merge.";
        return CheckRunRequestDto.builder()
                .name(CHECK_NAME)
                .headSha(headSha)
                .status(CheckRunStatus.COMPLETED)
                .conclusion(CheckRunConclusion.NEUTRAL)
                .title("No story linked")
                .summary(summary)
                .build();
    }
}
