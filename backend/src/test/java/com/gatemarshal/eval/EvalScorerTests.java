package com.gatemarshal.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.json.JsonMapper;

class EvalScorerTests {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static EvalCase pay12() {
        return new EvalCase(JSON.readTree("""
                {"id":"PAY-12","repo":"payment-service","base":"c57a6ee","head":"story/payment-confirmation-details","story":"PAY-12",
                 "ledger_as_of":"end of sprint 7",
                 "expect":{"verdicts":["drift"],
                   "drifts":[{"id":"contract-break","rule_keys":["contract.post_payments_returns_status"],"all_of":["checkout","status|response"]}],
                   "allowed":[{"id":"txn-from-order","rule_keys":[],"all_of":["transaction"]}]}}"""));
    }

    static String drift(String ruleKey, String title, String explanation) {
        return """
                {"type":"extra","rule_key":%s,"title":"%s","story_quote":null,"code_ref":null,"explanation":"%s","confidence":"high"}"""
                .formatted(ruleKey == null ? "null" : "\"" + ruleKey + "\"", title, explanation);
    }

    static DriftResult result(String verdict, String... drifts) {
        return DriftResult.parse("""
                {"verdict":"%s","summary":"s","story":{"key":"PAY-12","title":"t"},"vague_story":{"is_vague":false,"reason":null,"questions":[]},
                 "rules":[],"matches":[],"drifts":[%s],"release_note":"r"}""".formatted(verdict, String.join(",", drifts)));
    }

    @Test
    void theRealPay12AnswerPasses() {
        CaseScoreDto s = EvalScorer.score(pay12(), result("drift",
                drift(null, "Payment response no longer a plain status, which breaks checkout", "Checkout reads the status."),
                drift(null, "Transaction ID is made up from the order number", "x")), 20_000);

        assertThat(s.isPassed()).isTrue();
        assertThat(s.getCaught()).containsExactly("contract-break");
        assertThat(s.getAllowedFound()).containsExactly("Transaction ID is made up from the order number");
        assertThat(s.getFalseAlarms()).isEmpty();
    }

    @Test
    void aRuleKeyAloneIsEnough() {
        CaseScoreDto s = EvalScorer.score(pay12(), result("drift", drift("contract.post_payments_returns_status", "Shape", "x")), 1);

        assertThat(s.getCaught()).containsExactly("contract-break");
    }

    @Test
    void missingTheContractFailsEvenWithTheRightVerdict() {
        CaseScoreDto s = EvalScorer.score(pay12(), result("drift", drift(null, "Transaction ID is made up", "x")), 1);

        assertThat(s.isVerdictRight()).isTrue();
        assertThat(s.getMissed()).containsExactly("contract-break");
        assertThat(s.isPassed()).isFalse();
    }

    @Test
    void anUnexpectedDriftIsAFalseAlarm() {
        CaseScoreDto s = EvalScorer.score(pay12(), result("drift",
                drift(null, "Breaks checkout", "the response is no longer a status"),
                drift(null, "Logs the card number", "x")), 1);

        assertThat(s.getFalseAlarms()).containsExactly("Logs the card number");
        assertThat(s.isPassed()).isFalse();
    }

    @Test
    void allTermsMustMatchAndAlternativesAreAnyOf() {
        DriftExpectation e = pay12().getExpectedDrifts().get(0);

        assertThat(e.matches(result("drift", drift(null, "Breaks CHECKOUT", "new response shape")).getDrifts().get(0))).isTrue();
        assertThat(e.matches(result("drift", drift(null, "Breaks checkout", "slower")).getDrifts().get(0))).isFalse();
    }

    @Test
    void aWrongVerdictFails() {
        CaseScoreDto s = EvalScorer.score(pay12(), result("no_drift"), 1);

        assertThat(s.isVerdictRight()).isFalse();
        assertThat(s.getMissed()).containsExactly("contract-break");
    }

    @Test
    void aCaseThatCouldNotRunCountsItsDriftsAsMissed() {
        CaseScoreDto s = EvalScorer.failed(pay12(), "story PAY-12 not found", 5);

        assertThat(s.isPassed()).isFalse();
        assertThat(s.getMissed()).containsExactly("contract-break");
    }
}
