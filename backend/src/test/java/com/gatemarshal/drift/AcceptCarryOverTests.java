package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class AcceptCarryOverTests {

    @Test
    void aConfirmFollowsTheRuleWhenClaudeRenamesIt() {
        DriftCheckState before = Pay12Fixture.state().toBuilder().newRule("confirmation.transaction_id")
                .ruleDecision(DriftCheckState.RuleDecision.builder().key("confirmation.transaction_id").by("tech-lead")
                        .at("2027-01-06T09:00:00Z").build()).build();
        DriftResult renamed = DriftResult.parse(Pay12Fixture.JSON.replace("\"key\":\"confirmation.transaction_id\"",
                "\"key\":\"payment.confirmation_transaction_id\""));
        var carried = AcceptCarryOver.carryDecisions(before, "PAY-12", renamed, List.of("payment.confirmation_transaction_id"));
        assertThat(carried).extracting(DriftCheckState.RuleDecision::getKey).containsExactly("payment.confirmation_transaction_id");
        assertThat(AcceptCarryOver.carryDecisions(before, "PAY-13", renamed, List.of("payment.confirmation_transaction_id"))).isEmpty();
        assertThat(AcceptCarryOver.carryDecisions(before, "PAY-12", renamed, List.of())).isEmpty();
    }

    /** As Claude reported PAY-12 on payment-service#11. */
    private static final String CONTRACT = """
            {"type":"extra","rule_key":"contract.post_payments_returns_status","title":"Payment response changed in a way that breaks checkout",
             "story_quote":"Plan: return the transaction ID and masked card from payment-service so the UI can show them.",
             "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":20,"line_end":22,"snippet":"x"},
             "explanation":"e","confidence":"high"}""";
    private static final String TXN_ID = """
            {"type":"changed","rule_key":"confirmation.transaction_id","title":"Transaction ID is just the order number with a prefix",
             "story_quote":"The confirmation page shows the transaction ID.",
             "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":9,"line_end":9,"snippet":"x"},
             "explanation":"e","confidence":"medium"}""";

    private static DriftResult result(String... drifts) {
        return DriftResult.parse("{\"verdict\":\"" + (drifts.length == 0 ? "no_drift" : "drift") + "\",\"summary\":\"s\","
                + "\"drifts\":[" + String.join(",", drifts) + "],\"matches\":[]}");
    }

    private static DriftCheckState accepted(DriftResult result, int... drifts) {
        DriftCheckState.DriftCheckStateBuilder state = DriftCheckState.builder().headSha("4d867db").storyKey("PAY-12")
                .checkRunId(1).result(result);
        for (int d : drifts) {
            state.acceptance(DriftCheckState.Acceptance.builder().drift(d).title(result.getDrifts().get(d - 1).getTitle())
                    .by("sganes14").reason("support finds payments by order number for now").at("t").commit("4d867db").build());
        }
        return state.build();
    }

    @Test
    void theDemoPushFixesTheContractAndTheTxnIdAcceptMovesToDrift1() {
        // After the fix only the transaction ID drift is left, reworded and with a made-up rule key.
        String reworded = TXN_ID.replace("Transaction ID is just the order number with a prefix",
                "Transaction ID is built from the order number").replace("confirmation.transaction_id", "payment.transaction_id");
        List<DriftCheckState.Acceptance> carried = AcceptCarryOver.carry(accepted(result(CONTRACT, TXN_ID), 2), "PAY-12",
                result(reworded));
        assertThat(carried).hasSize(1);
        assertThat(carried.get(0).getDrift()).isEqualTo(1);
        assertThat(carried.get(0).getTitle()).isEqualTo("Transaction ID is built from the order number");
        assertThat(carried.get(0).getBy()).isEqualTo("sganes14");
        assertThat(carried.get(0).getCommit()).isEqualTo("4d867db");
    }

    @Test
    void theDemoPushCountsTheContractDriftAsFixed() {
        String reworded = TXN_ID.replace("Transaction ID is just the order number with a prefix",
                "Transaction ID is built from the order number");
        DriftCheckState before = accepted(result(CONTRACT, TXN_ID), 2);
        List<String> fixed = AcceptCarryOver.fixed(before, "PAY-12", result(reworded));
        assertThat(fixed).containsExactly("Payment response changed in a way that breaks checkout");
        // A later re-run keeps it fixed; if the drift comes back, it is open again.
        DriftCheckState after = before.toBuilder().result(result(reworded)).clearAcceptances().fixedDrifts(fixed).build();
        assertThat(AcceptCarryOver.fixed(after, "PAY-12", result(reworded))).containsExactly(
                "Payment response changed in a way that breaks checkout");
        assertThat(AcceptCarryOver.fixed(after, "PAY-12", result(reworded, CONTRACT))).isEmpty();
        assertThat(AcceptCarryOver.fixed(before, "PAY-13", result(reworded))).isEmpty();
    }

    @Test
    void aRerunWithTheSameDriftsKeepsTheAcceptsWhereverTheyMove() {
        List<DriftCheckState.Acceptance> carried = AcceptCarryOver.carry(accepted(result(CONTRACT, TXN_ID), 2), "PAY-12",
                result(TXN_ID, CONTRACT));
        assertThat(carried).extracting(DriftCheckState.Acceptance::getDrift).containsExactly(1);
    }

    @Test
    void anAcceptedDriftThatIsFixedIsGoneAndTheOtherStaysOpen() {
        List<DriftCheckState.Acceptance> carried = AcceptCarryOver.carry(accepted(result(CONTRACT, TXN_ID), 1), "PAY-12",
                result(TXN_ID));
        assertThat(carried).isEmpty();
    }

    @Test
    void aDifferentDriftIsNotAcceptedByAnOldAccept() {
        String other = """
                {"type":"changed","rule_key":null,"title":"Masked card shows the full card number",
                 "story_quote":"The confirmation page shows the masked card.",
                 "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":12,"line_end":12,"snippet":"x"},
                 "explanation":"e","confidence":"high"}""";
        assertThat(AcceptCarryOver.carry(accepted(result(CONTRACT, TXN_ID), 2), "PAY-12", result(other))).isEmpty();
    }

    @Test
    void differentRuleKeysNeedMoreThanSimilarTitles() {
        String a = TXN_ID.replace("confirmation.transaction_id", "payment.max_attempts");
        String b = TXN_ID.replace("The confirmation page shows the transaction ID.", "Something else entirely.")
                .replace("PaymentResult.java", "Other.java");
        assertThat(AcceptCarryOver.sameness(DriftResult.parse(result(a).getRoot().toString()).getDrifts().get(0),
                DriftResult.parse(result(b.replace("Transaction ID is just the order number with a prefix",
                        "Transaction ID is just the order number")).getRoot().toString()).getDrifts().get(0))).isZero();
    }

    @Test
    void anotherStoryOrNoDriftCarriesNothing() {
        DriftCheckState previous = accepted(result(CONTRACT, TXN_ID), 2);
        assertThat(AcceptCarryOver.carry(previous, "PAY-13", result(TXN_ID))).isEmpty();
        assertThat(AcceptCarryOver.carry(previous, "PAY-12", result())).isEmpty();
        assertThat(AcceptCarryOver.carry(null, "PAY-12", result(TXN_ID))).isEmpty();
    }

    @Test
    void twoAcceptsGoToTwoDriftsNotBothToOne() {
        List<DriftCheckState.Acceptance> carried = AcceptCarryOver.carry(accepted(result(CONTRACT, TXN_ID), 1, 2), "PAY-12",
                result(TXN_ID, CONTRACT));
        assertThat(carried).extracting(DriftCheckState.Acceptance::getDrift).containsExactly(1, 2);
        assertThat(carried.get(0).getTitle()).startsWith("Transaction ID");
    }
}
