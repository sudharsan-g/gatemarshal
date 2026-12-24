package com.gatemarshal.github.api;

import lombok.Getter;

/** A GitHub REST call failed. {@code status} is the HTTP status, or 0 when no response came back. */
@Getter
public class GitHubApiException extends RuntimeException {

    private final int status;

    public GitHubApiException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }
}
