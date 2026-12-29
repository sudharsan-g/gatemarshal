package com.gatemarshal.audit;

import lombok.Builder;
import lombok.Value;
import tools.jackson.databind.JsonNode;

/**
 * One drift check run as it happened (T41): the prompt sent to Claude and what came back, kept so
 * a team can look back at what was asked and answered on every push of a PR.
 */
@Value
@Builder(toBuilder = true)
public class CheckRunRecordDto {
    /** e.g. "20270111T093000Z-payment-service-11-4d867db"; set by the log when left null. */
    String id;
    String at;
    String repo;
    Integer pullRequest;
    String storyKey;
    String headSha;
    /** Who answered, e.g. "Claude via Claude Code (claude-opus-5-6)" or the samples. */
    String engine;
    /** The system prompt as sent. */
    String system;
    /** The whole user message as sent: ledger rules, story, epic, PR, diff and files. */
    String user;
    /** Claude's answer as it came back; null when there was none. */
    JsonNode answer;
    /** The result as posted on the PR, after drifts without evidence were taken out. */
    JsonNode posted;
    /** Why the run gave no result, when it failed. */
    String error;

    /** The verdict posted, or null. */
    public String getVerdict() {
        return posted == null ? null : posted.path("verdict").asString(null);
    }
}
