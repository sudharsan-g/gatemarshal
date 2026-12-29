package com.gatemarshal.tracker;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** A story as GateMarshal reads it from the work tracker (T15). */
@Value
@Builder(toBuilder = true)
public class StoryDto {
    String key;
    String summary;
    String type;
    String status;
    /** The tracker's status group: "new", "indeterminate" or "done" in Jira. */
    String statusCategory;
    /** The description as plain text; bullets start with "- ". */
    String description;
    /** The ideation-plan comment ("Plan: ..."), or null when the story has none. */
    String plan;
    @Singular
    List<String> labels;
    /** The epic the story belongs to (its parent, or a linked epic in another project); null when none. */
    String epicKey;
    String epicSummary;
    /** The epic's description as plain text: the rules every story of the epic must keep (T29). */
    String epicDescription;
    /** Other stories of the same epic, in any project, with their descriptions. */
    @Singular
    List<StorySummaryDto> siblings;
    String sprintName;
    /** "active", "closed" or "future". */
    String sprintState;
    /** Link to the story in the tracker, for the PR comment. */
    String url;

    public boolean isDone() {
        return "done".equals(statusCategory);
    }
}
