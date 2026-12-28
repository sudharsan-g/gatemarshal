package com.gatemarshal.claude;

import lombok.Builder;
import lombok.Value;
import tools.jackson.databind.JsonNode;

/** One Messages API call: a fixed system prompt, one user turn, and the JSON schema the answer must follow. */
@Value
@Builder
public class ClaudeRequestDto {
    /** For logs, e.g. "drift check sudharsan-g/payment-service#9 PAY-9". */
    String label;
    /** Identical on every request, so it is prompt-cached. */
    String system;
    /** Optional first block of the user turn, cached on its own (the ledger rules). */
    String cachedUserPrefix;
    String user;
    JsonNode schema;
    /** low ... max; null for the configured effort. */
    String effort;
}
