package com.gatemarshal.eval;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** How one case went. */
@Value
@Builder
public class CaseScoreDto {
    String caseId;
    String story;
    /** The verdict after the guardrail; null when the check failed to run. */
    String verdict;
    List<String> expectedVerdicts;
    boolean verdictRight;
    /** Expectation ids that a drift matched. */
    @Singular("caught")
    List<String> caught;
    /** Expectation ids no drift matched. */
    @Singular("missed")
    List<String> missed;
    /** Titles of drifts that match no expected or allowed drift. */
    @Singular
    List<String> falseAlarms;
    /** Titles of allowed drifts that were found. */
    @Singular("allowedFound")
    List<String> allowedFound;
    /** Drifts the guardrail did not count. */
    int unverified;
    long millis;
    /** Why the case could not be run, or null. */
    String error;
    String summary;

    public boolean isPassed() {
        return error == null && verdictRight && missed.isEmpty() && falseAlarms.isEmpty();
    }
}
