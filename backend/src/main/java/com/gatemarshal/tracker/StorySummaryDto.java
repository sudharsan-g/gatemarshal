package com.gatemarshal.tracker;

import lombok.Builder;
import lombok.Value;

/** A short view of a story, used for the siblings of a story in the same epic. */
@Value
@Builder
public class StorySummaryDto {
    String key;
    String summary;
    String type;
    String status;
    String statusCategory;
    /** The service label on the story, e.g. "refund-service"; null when it has none. */
    String service;
    /** The description as plain text; null when it has none (T29). */
    String description;
}
