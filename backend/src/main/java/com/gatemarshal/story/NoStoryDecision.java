package com.gatemarshal.story;

/** What GateMarshal does with a pull request that names no story. */
public enum NoStoryDecision {
    /** Failing check: the merge is blocked until a story key is added. */
    BLOCK,
    /** Neutral: the author is a bot (Dependabot, Renovate, ...). */
    BOT_AUTHOR,
    /** Neutral: someone with write access added the no-story label. */
    NO_STORY_LABEL,
    /** Neutral: blocking is turned off (GATEMARSHAL_REQUIRE_STORY=false). */
    NOT_REQUIRED;

    public boolean isBlocking() {
        return this == BLOCK;
    }
}
