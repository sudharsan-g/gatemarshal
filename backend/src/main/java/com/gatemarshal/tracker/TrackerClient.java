package com.gatemarshal.tracker;

import java.util.Optional;

/** The work tracker the stories live in (Jira for the demo). */
public interface TrackerClient {

    /** False when no tracker is set up; GateMarshal then checks PRs without reading stories. */
    boolean isConfigured();

    /** For logs and check text, e.g. "Jira (https://example.atlassian.net)". */
    String getDescription();

    /**
     * The story with its description, plan comment, epic, siblings and sprint.
     *
     * @return empty when no story has this key
     * @throws TrackerException when the tracker cannot be reached or refuses the request
     */
    Optional<StoryDto> findStory(String key);

    /** Adds a comment to the story. */
    void addComment(String key, String text);
}
