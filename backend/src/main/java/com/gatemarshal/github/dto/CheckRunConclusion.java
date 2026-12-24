package com.gatemarshal.github.dto;

/** Result of a completed check. GateMarshal uses SUCCESS, FAILURE (drift) and NEUTRAL (could not check). */
public enum CheckRunConclusion {
    SUCCESS, FAILURE, NEUTRAL, ACTION_REQUIRED, CANCELLED, SKIPPED, TIMED_OUT;

    public String apiValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
