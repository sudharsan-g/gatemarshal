package com.gatemarshal.audit;

import lombok.Builder;
import lombok.Value;

/** One line of the audit log (T41). Fields that don't apply to an event are null. */
@Value
@Builder(toBuilder = true)
public class AuditEventDto {
    /** ISO-8601 time, filled in by the log when left null. */
    String at;
    AuditEventType type;
    /** owner/name */
    String repo;
    Integer pullRequest;
    String storyKey;
    String headSha;
    /** GitHub login of the person who acted; null for GateMarshal's own checks. */
    String actor;
    /** Short result, e.g. the verdict, "refused", "recorded". */
    String outcome;
    /** One sentence on what happened. */
    String summary;
    /** The reason given, or why GateMarshal refused. */
    String reason;
    /** For a check: the saved run with its prompt and Claude's answer (see {@link AuditLog#findRun}). */
    String runId;
}
