package com.gatemarshal.drift;

import java.util.Optional;

/**
 * Compares a PR with its story. The Claude client (T16) implements this; until then
 * {@link SampleDriftChecker} answers from the sample outputs.
 */
public interface DriftChecker {

    /** Empty when this checker has no answer for the story (e.g. no sample for it yet). */
    Optional<DriftResult> check(DriftCheckRequestDto request);

    /** True when the checker reads the diff, files and ledger rules, so the context builder (T17) must fetch them. */
    default boolean needsContext() {
        return false;
    }

    /** Shown in the check output, e.g. "sample output" or "Claude". */
    String getDescription();
}
