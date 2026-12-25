package com.gatemarshal.claude;

import lombok.Builder;
import lombok.Value;

/** What came back from one Messages API call. */
@Value
@Builder
public class ClaudeReplyDto {
    String messageId;
    /** The model that answered; differs from the requested one when a refusal fallback ran. */
    String model;
    /** e.g. "end_turn", "max_tokens", "refusal", "schema_enforcement_failed". */
    String stopReason;
    /** The last text block: the JSON answer when stopReason is end_turn. */
    String text;
    long inputTokens;
    long cacheReadTokens;
    long cacheWriteTokens;
    long outputTokens;
    long elapsedMillis;

    public boolean isComplete() {
        return "end_turn".equals(stopReason);
    }

    /** One line for the log, e.g. "claude-opus-5-6 end_turn, 9,120 in (8,000 cached), 1,450 out, 21.3 s". */
    public String getUsageLine() {
        return String.format("%s %s, %,d in (%,d cache read, %,d cache write), %,d out, %.1f s", model, stopReason,
                inputTokens, cacheReadTokens, cacheWriteTokens, outputTokens, elapsedMillis / 1000.0);
    }
}
