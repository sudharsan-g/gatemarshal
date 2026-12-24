package com.gatemarshal.github;

import lombok.Builder;
import lombok.Value;

/**
 * What the dispatcher decided for one delivery: a description for the log and, unless the event
 * is ignored, the work to run in the background.
 *
 * <pre>
 * WebhookRoute.builder().description("check owner/repo#7").work(() -> ...).build();   // run
 * WebhookRoute.builder().description("check_run.completed").build();                  // ignore
 * </pre>
 */
@Value
@Builder
public class WebhookRoute {

    String description;
    Runnable work;

    public boolean isIgnored() {
        return work == null;
    }
}
