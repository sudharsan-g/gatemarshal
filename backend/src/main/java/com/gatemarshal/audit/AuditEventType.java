package com.gatemarshal.audit;

import com.fasterxml.jackson.annotation.JsonValue;

/** What happened, as the audit log names it (T41). */
public enum AuditEventType {
    /** A drift check finished; the outcome is the verdict, or no_story / story_not_found. */
    CHECK,
    /** A check ended neutral because a tracker or Claude could not be reached. */
    CHECK_FAILED,
    /** Someone pressed Re-run on the check. */
    RERUN,
    /** A reviewer accepted a drift, with a reason. */
    ACCEPT,
    /** An accept, confirm or drop that GateMarshal refused: the PR author, a bot or AI agent, or not a reviewer. */
    APPROVAL_REFUSED,
    /** A reviewer confirmed a new rule for the ledger. */
    RULE_CONFIRMED,
    /** A reviewer dropped a new rule, with a reason. */
    RULE_DROPPED,
    /** A merge was recorded in the ledger, or why it was not. */
    LEDGER,
    /** A service's day-one baseline was read into the ledger, or why it was not (T39). */
    BASELINE;

    /** The lower-case name used in the log file and the API, e.g. "approval_refused". */
    @JsonValue
    public String apiValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public static AuditEventType fromApiValue(String value) {
        return valueOf(value.toUpperCase(java.util.Locale.ROOT));
    }
}
