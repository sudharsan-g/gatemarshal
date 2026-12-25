package com.gatemarshal.tracker;

import lombok.Getter;

/** A work-tracker call failed. {@code status} is the HTTP status, or 0 when no response came back. */
@Getter
public class TrackerException extends RuntimeException {

    private final int status;

    public TrackerException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }
}
