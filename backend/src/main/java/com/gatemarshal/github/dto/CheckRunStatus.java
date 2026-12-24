package com.gatemarshal.github.dto;

public enum CheckRunStatus {
    QUEUED, IN_PROGRESS, COMPLETED;

    public String apiValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
