package com.gatemarshal.context;

import lombok.Builder;
import lombok.Value;

/** One business rule from the ledger index (ledger.json), current version only. */
@Value
@Builder
public class LedgerRuleDto {
    /** Stable dotted key, e.g. "checkout.stock_reserved_at_add_to_cart". */
    String key;
    /** The rule as production follows it today, in one sentence. */
    String statement;
    /** The service (repository name) the rule lives in, e.g. "checkout-service". */
    String service;
    /** The story that last set the rule; shown to Claude, never used to pick rules. */
    String storyKey;
    /** Repository-relative file where the rule is implemented; null when unknown. */
    String codeFile;
}
