package com.gatemarshal.tracker;

import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;

/**
 * The check posted when a PR names a story key the tracker does not know: a typo, a deleted
 * story, or a key from another project. It blocks the merge, like a missing key.
 */
public final class StoryNotFoundCheck {

    private StoryNotFoundCheck() {
    }

    /** A completed failure check; the caller fills in name and head SHA when it creates a new check. */
    public static CheckRunRequestDto request(String storyKey, String trackerDescription) {
        return CheckRunRequestDto.builder()
                .status(CheckRunStatus.COMPLETED)
                .conclusion(CheckRunConclusion.FAILURE)
                .title("Story " + storyKey + " not found")
                .summary("This PR names **" + storyKey + "**, but there is no story with that key in "
                        + trackerDescription + ", so GateMarshal cannot check the PR against it and it cannot be merged yet.\n\n"
                        + "Check the key for a typo, or that the story was not deleted or moved to another project. "
                        + "Fix the key in the **PR title** (preferred), the branch name or the description; editing the "
                        + "title re-runs the check.")
                .build();
    }
}
