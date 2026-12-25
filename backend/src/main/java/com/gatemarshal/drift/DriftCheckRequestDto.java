package com.gatemarshal.drift;

import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;

import lombok.Builder;
import lombok.Value;

/** What to check: one PR at one commit against one story. The context builder (T17) adds the rest. */
@Value
@Builder
public class DriftCheckRequestDto {

    RepoRefDto repo;
    int pullRequestNumber;
    String title;
    String body;
    String baseRef;
    String headRef;
    String headSha;
    String storyKey;
    /** The story from the tracker, with plan, epic and siblings; null when no tracker is configured. */
    StoryDto story;
}
