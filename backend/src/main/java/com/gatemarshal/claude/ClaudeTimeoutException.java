package com.gatemarshal.claude;

/**
 * Claude did not answer in time (T42). Not retried: a second try of the same big prompt would
 * keep the reviewer waiting twice as long for the same neutral result.
 */
public class ClaudeTimeoutException extends ClaudeException {

    private final long timeoutSeconds;

    public ClaudeTimeoutException(String message, long timeoutSeconds) {
        super(message);
        this.timeoutSeconds = timeoutSeconds;
    }

    public long getTimeoutSeconds() {
        return timeoutSeconds;
    }
}
