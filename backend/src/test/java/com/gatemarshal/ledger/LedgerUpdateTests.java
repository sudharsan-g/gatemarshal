package com.gatemarshal.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.context.LedgerClient;
import com.gatemarshal.context.LedgerRuleDto;
import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class LedgerUpdateTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HEAD = "9f1c2d3000000000000000000000000000000000";
    private static final String MERGE = "abcdef1000000000000000000000000000000000";

    private static String fixture(String path) {
        try (InputStream in = LedgerUpdateTests.class.getResourceAsStream("/ledger/" + path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Optional<String> current(String path) {
        return Optional.ofNullable(fixture(path));
    }

    // ---- same format as scripts/seed_ledger.py ----

    @Test
    void ledgerJsonIsWrittenExactlyAsPythonWroteIt() {
        String ledger = fixture("ledger.json");
        assertThat(PythonJson.write(JSON.readTree(ledger))).isEqualTo(ledger);
    }

    @Test
    void serviceAndRuleNodesAreRenderedExactlyAsSeeded() {
        JsonNode index = JSON.readTree(fixture("ledger.json"));
        assertThat(LedgerRenderer.service(index, service(index, "payment-service"))).isEqualTo(fixture("services/payment-service.md"));
        for (String key : List.of("payment.max_attempts", "contract.post_payments_returns_status", "payment.failure_notice")) {
            String node = fixture("rules/" + key + ".md");
            assertThat(LedgerRenderer.rule(index, LedgerRenderer.find(index.path("rules"), key), LedgerRenderer.snippetOf(node)))
                    .as(key).isEqualTo(node);
        }
    }

    private static JsonNode service(JsonNode index, String name) {
        for (JsonNode s : index.path("services")) {
            if (name.equals(s.path("name").asString())) {
                return s;
            }
        }
        throw new AssertionError(name);
    }

    // ---- the PAY-12 demo merge ----

    /** PAY-12 after the fix: the contract is kept, the transaction ID drift accepted. */
    private static final String PAY12_RESULT = """
            {"verdict":"drift","summary":"s","story":{"key":"PAY-12","title":"Show payment details on the order confirmation page"},
             "rules":[
              {"key":"contract.post_payments_returns_status","statement":"STATEMENT-UNCHANGED","status":"unchanged","story_quote":null,
               "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":18,"line_end":21,"snippet":"    @PostMapping\\n    public PaymentStatus pay(@RequestBody Order order) {"}},
              {"key":"confirmation.transaction_id","statement":"A paid order gets a transaction ID made of \\"txn-\\" plus the order number.","status":"added",
               "story_quote":"The confirmation page shows the transaction ID.",
               "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentDetails.java","line_start":7,"line_end":7,"snippet":"        return \\"txn-\\" + orderId;"}},
              {"key":"confirmation.card_last4_only","statement":"Only the last 4 digits of the card are returned, never the full number.","status":"added",
               "story_quote":"It shows the last 4 digits of the card, never the full number.",
               "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentDetails.java","line_start":11,"line_end":12,"snippet":"x\\ny"}},
              {"key":"Not A Key","statement":"ignored","status":"added","story_quote":null,"code_ref":null}],
             "drifts":[
              {"type":"changed","rule_key":"confirmation.transaction_id","title":"Transaction ID is built from the order number, not taken from the payment",
               "story_quote":"The confirmation page shows the transaction ID.","code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentDetails.java","line_start":7,"line_end":7,"snippet":"x"},
               "explanation":"e","confidence":"medium"}],
             "matches":[],
             "release_note":"Payment details for the confirmation page: a transaction ID and the last 4 digits of the card."}
            """;

    private static DriftCheckState pay12(boolean accepted) {
        DriftCheckState.DriftCheckStateBuilder state = DriftCheckState.builder().headSha(HEAD).storyKey("PAY-12").checkRunId(1)
                .result(DriftResult.parse(PAY12_RESULT)).fixedDrift("Payment response changed in a way that breaks checkout");
        if (accepted) {
            state.acceptance(DriftCheckState.Acceptance.builder().drift(1)
                    .title("Transaction ID is built from the order number, not taken from the payment").by("sganes14")
                    .reason("support finds payments by order number for now").at("2027-01-07T10:00:00Z").commit("4d867db").build());
        }
        return state.build();
    }

    private static MergeFactsDto facts(DriftCheckState state) {
        return MergeFactsDto.builder().owner("sudharsan-g").service("payment-service").pullRequestNumber(11)
                .pullRequestUrl("https://github.com/sudharsan-g/payment-service/pull/11").mergeCommitSha(MERGE)
                .mergedOn(LocalDate.of(2027, 1, 7)).state(state).storySummary("Show payment details on the order confirmation page")
                .storyDescription("Owner: Arjun Mehta.\nRules:\n- The confirmation page shows the transaction ID.")
                .epicKey("PAY-5").sprint(8).build();
    }

    @Test
    void thePay12MergeIsRecorded() {
        LedgerChangeDto change = LedgerUpdate.apply(fixture("ledger.json"), facts(pay12(true)), LedgerUpdateTests::current);

        assertThat(change.isAlreadyRecorded()).isFalse();
        assertThat(change.getMessage()).isEqualTo("PAY-12: merged PR #11 (1 drift fixed, 1 accepted)");
        assertThat(change.getFiles().keySet()).containsExactlyInAnyOrder("stories/2027/sprint-08/PAY-12.md",
                "rules/contract.post_payments_returns_status.md", "rules/confirmation.transaction_id.md",
                "rules/confirmation.card_last4_only.md", "services/payment-service.md", "services/checkout-service.md",
                "ledger.json");

        JsonNode index = JSON.readTree(change.getFiles().get("ledger.json"));
        JsonNode story = LedgerRenderer.find(index.path("stories"), "PAY-12");
        assertThat(story.path("sprint").asInt()).isEqualTo(8);
        assertThat(story.path("resolution").asString())
                .isEqualTo("Merged; 1 drift fixed, 1 accepted (accepted by @sganes14); recorded by GateMarshal");
        assertThat(story.path("rules").toString()).isEqualTo(
                "[\"contract.post_payments_returns_status\",\"confirmation.transaction_id\",\"confirmation.card_last4_only\"]");
        assertThat(story.path("accepted_drifts").get(0).path("by").asString()).isEqualTo("@sganes14");
        assertThat(story.path("open_drifts")).isEmpty();
        // The last story of the index: sprint 8 sorts after sprint 7.
        assertThat(index.path("stories").get(index.path("stories").size() - 1).path("key").asString()).isEqualTo("PAY-12");

        // The unchanged contract keeps its statement and timeline; only its code location moves.
        JsonNode contract = LedgerRenderer.find(index.path("rules"), "contract.post_payments_returns_status");
        assertThat(contract.path("statement").asString()).startsWith("Contract between checkout-service and payment-service");
        assertThat(contract.path("timeline")).hasSize(1);
        assertThat(contract.path("code_ref").path("commit").asString()).isEqualTo(HEAD);

        // The new rule, with the accepted drift on it, is a current rule GateMarshal sends to the next check.
        JsonNode txn = LedgerRenderer.find(index.path("rules"), "confirmation.transaction_id");
        assertThat(txn.path("accepted_drift").path("by").asString()).isEqualTo("@sganes14");
        assertThat(txn.path("code_ref").path("url").asString()).isEqualTo(
                "https://github.com/sudharsan-g/payment-service/blob/" + HEAD + "/src/main/java/com/shopflow/payment/PaymentDetails.java#L7");
        assertThat(LedgerRenderer.find(index.path("rules"), "Not A Key")).isNull();
        List<LedgerRuleDto> rules = LedgerClient.parse(change.getFiles().get("ledger.json"), "payment-service");
        assertThat(rules).extracting(LedgerRuleDto::getKey).contains("confirmation.transaction_id", "confirmation.card_last4_only");

        String storyNode = change.getFiles().get("stories/2027/sprint-08/PAY-12.md");
        assertThat(storyNode).startsWith("# PAY-12: Show payment details on the order confirmation page\n\n"
                + "- Service: [[payment-service]] · Epic: PAY-5\n- Sprint 8 · Done · Merged; 1 drift fixed")
                .contains("## Story\n\nOwner: Arjun Mehta.")
                .contains("Merged as `abcdef1` on 2027-01-07. Last check: commit `9f1c2d3`, verdict drift.")
                .contains("- Fixed before merge: Payment response changed in a way that breaks checkout")
                .contains("- Accepted: Transaction ID is built from the order number, not taken from the payment. By @sganes14 on `4d867db`: \"support finds payments by order number for now\"")
                .contains("**Release note:** Payment details");

        assertThat(change.getFiles().get("rules/confirmation.transaction_id.md"))
                .contains("**Current rule** (current, from [[PAY-12]]): A paid order gets a transaction ID")
                .contains("```java\n        return \"txn-\" + orderId;\n```")
                .contains("- Sprint 8, [[PAY-12]] (current):")
                .contains("## Accepted drift\n\n[[PAY-12]]: Transaction ID is built from the order number, not taken from the payment. Accepted by @sganes14");
        String service = change.getFiles().get("services/payment-service.md");
        assertThat(service).contains("- Ledger built from main at `abcdef1`")
                .contains("- [[confirmation.transaction_id]]: A paid order gets")
                .contains("- Sprint 8: [[PAY-12]] Show payment details on the order confirmation page")
                .endsWith("## Accepted drifts\n\n- [[PAY-12]]: Transaction ID is built from the order number, not taken from the payment. Accepted by @sganes14: \"support finds payments by order number for now\"\n");
    }

    @Test
    void theSameMergeTwiceIsRecordedOnce() {
        LedgerChangeDto first = LedgerUpdate.apply(fixture("ledger.json"), facts(pay12(true)), LedgerUpdateTests::current);
        LedgerChangeDto again = LedgerUpdate.apply(first.getFiles().get("ledger.json"), facts(pay12(true)), LedgerUpdateTests::current);
        assertThat(again.isAlreadyRecorded()).isTrue();
    }

    @Test
    void aChangedRuleSupersedesTheOldStatement() {
        String changed = PAY12_RESULT.replace("\"STATEMENT-UNCHANGED\",\"status\":\"unchanged\"",
                "\"POST /payments returns the status, the transaction ID and the last 4 card digits.\",\"status\":\"changed\"");
        DriftCheckState state = pay12(true).toBuilder().result(DriftResult.parse(changed)).build();
        LedgerChangeDto change = LedgerUpdate.apply(fixture("ledger.json"), facts(state), LedgerUpdateTests::current);
        JsonNode contract = LedgerRenderer.find(JSON.readTree(change.getFiles().get("ledger.json")).path("rules"),
                "contract.post_payments_returns_status");
        assertThat(contract.path("statement").asString()).startsWith("POST /payments returns the status, the transaction ID");
        assertThat(contract.path("story_key").asString()).isEqualTo("PAY-12");
        assertThat(contract.path("timeline").get(0).path("status").asString()).isEqualTo("superseded");
        assertThat(contract.path("timeline").get(1).path("story_key").asString()).isEqualTo("PAY-12");
        assertThat(change.getFiles().get("rules/contract.post_payments_returns_status.md"))
                .contains("- Sprint 7, [[CHK-11]] (superseded):").contains("- Sprint 8, [[PAY-12]] (current): POST /payments")
                .contains("- Service: [[payment-service]], binds [[checkout-service]]");
        // checkout-service binds the contract, so its node shows the new statement too.
        assertThat(change.getFiles().get("services/checkout-service.md")).contains("- [[contract.post_payments_returns_status]]: POST /payments returns the status");
    }

    @Test
    void aRemovedRuleLeavesTheCurrentRules() {
        String removed = PAY12_RESULT.replace("\"STATEMENT-UNCHANGED\",\"status\":\"unchanged\"", "\"gone\",\"status\":\"removed\"");
        DriftCheckState state = pay12(false).toBuilder().result(DriftResult.parse(removed)).build();
        LedgerChangeDto change = LedgerUpdate.apply(fixture("ledger.json"), facts(state), LedgerUpdateTests::current);
        assertThat(LedgerClient.parse(change.getFiles().get("ledger.json"), "payment-service"))
                .extracting(LedgerRuleDto::getKey).doesNotContain("contract.post_payments_returns_status");
        assertThat(change.getFiles().get("rules/contract.post_payments_returns_status.md")).startsWith(
                "# contract.post_payments_returns_status\n\n**Removed** (by [[PAY-12]]). Last rule: Contract between");
        assertThat(change.getMessage()).isEqualTo("PAY-12: merged PR #11 (1 drift fixed, 1 open at merge)");
    }

    @Test
    void countsReadNaturally() {
        DriftCheckState none = DriftCheckState.builder().storyKey("PAY-13").headSha(HEAD)
                .result(DriftResult.parse("{\"verdict\":\"no_drift\",\"drifts\":[],\"rules\":[]}")).build();
        assertThat(LedgerUpdate.counts(none, List.of(), List.of())).isEqualTo("no drift");
        DriftCheckState vague = none.toBuilder().result(DriftResult.parse("{\"verdict\":\"needs_clarification\",\"drifts\":[]}")).build();
        assertThat(LedgerUpdate.counts(vague, List.of(), List.of())).isEqualTo("needs clarification");
    }
}
