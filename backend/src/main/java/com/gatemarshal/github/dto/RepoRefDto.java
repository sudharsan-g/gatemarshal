package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** The repository an event belongs to, plus the App installation that can act on it. */
@Value
@Builder
public class RepoRefDto {

    String owner;
    String name;
    long installationId;

    /** {@code owner/name}, e.g. "sudharsan-g/payment-service". */
    public String getFullName() {
        return owner + "/" + name;
    }
}
