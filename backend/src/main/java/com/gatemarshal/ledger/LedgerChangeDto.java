package com.gatemarshal.ledger;

import java.util.Map;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** The files one merge changes in the ledger repo, and the commit message. */
@Value
@Builder
public class LedgerChangeDto {
    /** Path in the ledger repo to its new text, ledger.json included. */
    @Singular
    Map<String, String> files;
    /** e.g. "PAY-12: merged PR #11 (1 drift fixed, 1 accepted)". */
    String message;
    /** New rules this merge added, waiting for the tech lead's confirmation (T27). */
    @Singular
    java.util.List<String> awaitingRules;
    /** New rules a reviewer confirmed before the merge (T30). */
    @Singular
    java.util.List<String> confirmedRules;
    /** New rules a reviewer dropped before the merge (T30). */
    @Singular
    java.util.List<String> droppedRules;
    /** Rules not recorded because their code wasn't found at the merged commit (T27). */
    @Singular
    java.util.List<String> unverifiedRules;
    /** True when this merge is in the ledger already (a re-delivered webhook): nothing to commit. */
    boolean alreadyRecorded;
}
