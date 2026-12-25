package com.gatemarshal.story;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** Which story a pull request is for. {@code storyKey} is null when none was found. */
@Value
@Builder
public class StoryReferenceDto {

    /** The story to check against, e.g. "PAY-118" or "REF-201a". */
    String storyKey;
    StorySource source;
    /** Every distinct key found anywhere in the PR, in the order found. */
    @Singular
    List<String> allKeys;
    /** More than one key where the story key came from, e.g. a title "PAY-118, PAY-140: ...". */
    boolean ambiguous;

    public boolean isFound() {
        return storyKey != null;
    }
}
