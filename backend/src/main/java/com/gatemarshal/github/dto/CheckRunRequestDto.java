package com.gatemarshal.github.dto;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/**
 * Create or update a check run. Null fields are left out of the request, so an update changes
 * only what is set. {@code conclusion} is required when status is COMPLETED.
 */
@Value
@Builder(toBuilder = true)
public class CheckRunRequestDto {

    /** Check name shown on the PR, e.g. "GateMarshal". Required on create. */
    String name;
    /** Commit the check is for. Required on create. */
    String headSha;
    CheckRunStatus status;
    CheckRunConclusion conclusion;
    /** Our own reference, e.g. the webhook delivery ID. */
    String externalId;
    String detailsUrl;
    /** Output shown in the Checks tab; title and summary are needed for any output. */
    String title;
    String summary;
    String text;
    @Singular
    List<CheckRunActionDto> actions;
}
