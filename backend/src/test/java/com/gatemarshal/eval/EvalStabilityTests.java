package com.gatemarshal.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/** T43: repeating each case shows which answers change from run to run. */
class EvalStabilityTests {

    private static CaseScoreDto score(String id, int round, List<String> caught, int allowed) {
        return CaseScoreDto.builder().caseId(id).story(id).round(round).verdict("drift").expectedVerdicts(List.of("drift"))
                .verdictRight(true).caught(caught).missed(caught.isEmpty() ? List.of("payout-held") : List.of())
                .allowedFound(java.util.Collections.nCopies(allowed, "Approver missing")).build();
    }

    private static EvalRunDto run(int rounds, CaseScoreDto... scores) {
        return EvalRunDto.builder().startedAt(Instant.parse("2026-12-29T18:00:00Z")).engine("stand-in").rounds(rounds)
                .scores(List.of(scores)).build();
    }

    @Test
    void aCaseWhoseAnswerChangesIsUnstable() {
        EvalRunDto run = run(3,
                score("REF-12", 1, List.of("payout-held"), 1), score("REF-12", 2, List.of("payout-held"), 0),
                score("REF-12", 3, List.of("payout-held"), 1),
                score("PAY-13", 1, List.of("payout-held"), 0), score("PAY-13", 2, List.of("payout-held"), 0),
                score("PAY-13", 3, List.of("payout-held"), 0));

        // Both pass every time, but REF-12 reports the extra (allowed) finding only sometimes.
        assertThat(run.getUnstableCases()).containsExactly("REF-12");
        assertThat(run.getStablePasses()).isEqualTo(2);
        assertThat(run.getSummary()).endsWith("3 rounds: 2/2 cases passed every time, unstable REF-12");
        assertThat(EvalReport.markdown(run)).contains("## Stability", "| REF-12 #2 |", "| REF-12 | 2 | ✅ pass |");
        assertThat(EvalReport.json(run)).contains("\"rounds\" : 3", "\"unstable\" : [ \"REF-12\" ]", "\"passed_every_round\" : 2");
    }

    @Test
    void aCaseThatFailsOnceDoesNotPassEveryTime() {
        EvalRunDto run = run(2, score("REF-9", 1, List.of("payout-held"), 0), score("REF-9", 2, List.of(), 0));

        assertThat(run.getStablePasses()).isZero();
        assertThat(run.getUnstableCases()).containsExactly("REF-9");
    }

    @Test
    void oneRoundSaysNothingAboutStability() {
        EvalRunDto run = run(1, score("REF-9", 1, List.of("payout-held"), 0));

        assertThat(run.getSummary()).doesNotContain("rounds");
        assertThat(EvalReport.markdown(run)).doesNotContain("Stability").contains("| REF-9 |");
    }
}
