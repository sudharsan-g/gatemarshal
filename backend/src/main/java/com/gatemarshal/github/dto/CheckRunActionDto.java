package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/**
 * A button on the check run, e.g. "Accept drift". GitHub limits: label 20 characters,
 * description 40, identifier 20, at most 3 buttons per check run.
 */
@Value
@Builder
public class CheckRunActionDto {

    String label;
    String description;
    /** Comes back as requested_action.identifier in the check_run webhook. */
    String identifier;
}
