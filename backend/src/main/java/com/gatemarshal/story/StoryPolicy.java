package com.gatemarshal.story;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.PullRequestEventDto;

/**
 * Decides what happens to a pull request without a story key: block it, or let it through with a
 * neutral check when it is from a bot or carries the {@value #NO_STORY_LABEL} label.
 */
@Component
public class StoryPolicy {

    /** Label that marks a PR as deliberately having no story (dependency bump, typo fix). */
    public static final String NO_STORY_LABEL = "no-story";

    private final boolean requireStory;
    private final StoryIdExtractor storyIds;

    public StoryPolicy(@Value("${gatemarshal.tracker.require-story:true}") boolean requireStory, StoryIdExtractor storyIds) {
        this.requireStory = requireStory;
        this.storyIds = storyIds;
    }

    public boolean isRequireStory() {
        return requireStory;
    }

    public NoStoryDecision decide(PullRequestEventDto pr) {
        if (pr.getAuthor() != null && pr.getAuthor().isBot()) {
            return NoStoryDecision.BOT_AUTHOR;
        }
        if (pr.getLabels().stream().anyMatch(NO_STORY_LABEL::equalsIgnoreCase)) {
            return NoStoryDecision.NO_STORY_LABEL;
        }
        return requireStory ? NoStoryDecision.BLOCK : NoStoryDecision.NOT_REQUIRED;
    }

    /** The check to post for a PR that names no story. */
    public CheckRunRequestDto noStoryCheck(PullRequestEventDto pr) {
        return NoStoryCheck.request(pr.getHeadSha(), storyIds.getProjectKeys(), decide(pr));
    }
}
