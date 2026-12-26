package com.gatemarshal.context;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** One business rule from the ledger index (ledger.json), current version only. */
@Value
@Builder(toBuilder = true)
public class LedgerRuleDto {
    /** Stable dotted key, e.g. "checkout.stock_reserved_at_add_to_cart". */
    String key;
    /** The rule as production follows it today, in one sentence. */
    String statement;
    /** The service (repository name) the rule lives in, e.g. "checkout-service". */
    String service;
    /** Every service the rule binds: the home service plus, for a contract, the other side. */
    @Singular("boundService")
    List<String> services;
    /** The story that last set the rule; shown to Claude, never used to pick rules. */
    String storyKey;
    /** Repository-relative file where the rule is implemented; null when unknown. */
    String codeFile;
}
