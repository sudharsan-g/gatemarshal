package com.gatemarshal.github.event;

/** A GitHub account that caused an event. {@code type} is "User", "Bot" or "Organization". */
public record Actor(String login, String type) {

    /** True for GitHub App and bot accounts. Finer AI-agent filtering lives in the approval policy (T23). */
    public boolean isBot() {
        return "Bot".equalsIgnoreCase(type) || (login != null && login.endsWith("[bot]"));
    }
}
