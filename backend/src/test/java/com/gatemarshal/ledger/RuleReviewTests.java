package com.gatemarshal.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gatemarshal.context.LedgerClient;
import com.gatemarshal.context.LedgerRuleDto;
import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RuleReviewTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PR = "https://github.com/sudharsan-g/payment-service/pull/11";

    /** The ledger after the PAY-12 merge, as files. */
    private final Map<String, String> ledger = new HashMap<>();

    private static String fixture(String path) {
        try (InputStream in = RuleReviewTests.class.getResourceAsStream("/ledger/" + path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void mergePay12() {
        String result = """
                {"verdict":"no_drift","summary":"s","drifts":[],"matches":[],"rules":[
                 {"key":"confirmation.transaction_id","statement":"A paid order gets a transaction ID made of txn- plus the order number.",
                  "status":"added","story_quote":null,
                  "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":7,"line_end":7,"snippet":"        return \\"txn-\\" + orderId;"}},
                 {"key":"confirmation.card_last4_only","statement":"Only the last 4 digits of the card are returned.",
                  "status":"added","story_quote":null,
                  "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentResult.java","line_start":12,"line_end":13,"snippet":"a\\nb"}}]}""";
        DriftCheckState state = DriftCheckState.builder().headSha("4d867db0").storyKey("PAY-12").result(DriftResult.parse(result)).build();
        LedgerChangeDto merged = LedgerUpdate.apply(fixture("ledger.json"), MergeFactsDto.builder().owner("sudharsan-g")
                .service("payment-service").pullRequestNumber(11).pullRequestUrl(PR).mergeCommitSha("9307dc1")
                .mergedOn(LocalDate.of(2027, 1, 7)).state(state).storySummary("Show payment details")
                .storyDescription("Owner: Arjun Mehta.\n\nRules:\n- The confirmation page shows the transaction ID.").sprint(8).build(),
                p -> Optional.ofNullable(fixture(p)));
        ledger.put("ledger.json", fixture("ledger.json"));
        ledger.putAll(merged.getFiles());
    }

    private RuleReview.Outcome review(RuleReview.Request.RequestBuilder req) {
        RuleReview.Outcome outcome = RuleReview.apply(ledger.get("ledger.json"),
                req.pullRequestUrl(PR).by("sganes14").on(LocalDate.of(2027, 1, 8)).build(), p -> Optional.ofNullable(ledger.get(p)));
        if (outcome.getChange() != null) {
            ledger.putAll(outcome.getChange().getFiles());
        }
        return outcome;
    }

    private JsonNode rule(String key) {
        return LedgerRenderer.find(JSON.readTree(ledger.get("ledger.json")).path("rules"), key);
    }

    private boolean checksUse(String key) {
        return LedgerClient.parse(ledger.get("ledger.json"), "payment-service").stream().map(LedgerRuleDto::getKey).anyMatch(key::equals);
    }

    @Test
    void confirmingARuleMakesItCurrent() {
        assertThat(checksUse("confirmation.transaction_id")).isFalse();
        RuleReview.Outcome out = review(RuleReview.Request.builder().ruleKey("confirmation.transaction_id"));

        assertThat(out.getProblem()).isNull();
        assertThat(out.getChange().getMessage()).isEqualTo("PAY-12: rule confirmation.transaction_id confirmed by @sganes14");
        assertThat(checksUse("confirmation.transaction_id")).isTrue();
        assertThat(rule("confirmation.transaction_id").path("timeline").get(0).path("status").asString()).isEqualTo("current");
        assertThat(ledger.get("rules/confirmation.transaction_id.md"))
                .contains("**Current rule** (current, from [[PAY-12]]): A paid order gets a transaction ID")
                .contains("- Confirmed by @sganes14 on 2027-01-08")
                .contains("```java\n        return \"txn-\" + orderId;\n```");
        String story = ledger.get("stories/2027/sprint-08/PAY-12.md");
        assertThat(story).contains("- [[confirmation.transaction_id]]\n- [[confirmation.card_last4_only]] (awaiting confirmation)")
                .contains("## Story\n\nOwner: Arjun Mehta.\n\nRules:\n- The confirmation page shows the transaction ID.\n\n## GateMarshal check");
        String service = ledger.get("services/payment-service.md");
        assertThat(service).contains("- [[confirmation.transaction_id]]: A paid order gets")
                .contains("## Awaiting confirmation\n\n- [[confirmation.card_last4_only]]");
    }

    @Test
    void confirmAllAndARewording() {
        review(RuleReview.Request.builder().ruleKey("confirmation.card_last4_only")
                .statement("The confirmation page shows only the card's last 4 digits, never the full number."));
        assertThat(rule("confirmation.card_last4_only").path("statement").asString()).startsWith("The confirmation page shows only");
        assertThat(rule("confirmation.card_last4_only").path("extracted_statement").asString()).isEqualTo("Only the last 4 digits of the card are returned.");
        assertThat(ledger.get("rules/confirmation.card_last4_only.md")).contains("reworded from: Only the last 4 digits")
                .contains("- Sprint 8, [[PAY-12]] (current): The confirmation page shows only");

        RuleReview.Outcome all = review(RuleReview.Request.builder().allRules(true));
        assertThat(all.getChange().getMessage()).isEqualTo("PAY-12: rule confirmation.transaction_id confirmed by @sganes14");
        assertThat(ledger.get("services/payment-service.md")).doesNotContain("## Awaiting confirmation");
        assertThat(review(RuleReview.Request.builder().allRules(true)).getProblem())
                .isEqualTo("No rules from PAY-12 are waiting for confirmation.");
    }

    @Test
    void droppingARuleNeedsAReasonAndTakesItOut() {
        assertThat(review(RuleReview.Request.builder().drop(true).ruleKey("confirmation.card_last4_only")).getProblem())
                .isEqualTo("A reason is required to drop a rule: `/gatemarshal drop confirmation.card_last4_only <reason>`.");
        RuleReview.Outcome out = review(RuleReview.Request.builder().drop(true).ruleKey("confirmation.card_last4_only")
                .reason("same as PAY-3's card rule"));
        assertThat(out.getChange().getMessage()).isEqualTo("PAY-12: rule confirmation.card_last4_only dropped by @sganes14");
        assertThat(checksUse("confirmation.card_last4_only")).isFalse();
        assertThat(ledger.get("rules/confirmation.card_last4_only.md"))
                .contains("**Dropped** (from [[PAY-12]]) by @sganes14 on 2027-01-08: \"same as PAY-3's card rule\"");
        assertThat(ledger.get("services/payment-service.md")).doesNotContain("confirmation.card_last4_only");
        assertThat(ledger.get("stories/2027/sprint-08/PAY-12.md")).contains("- [[confirmation.card_last4_only]] (dropped)");
    }

    @Test
    void wrongRulesAreAnsweredWithWhatWaits() {
        assertThat(review(RuleReview.Request.builder().ruleKey("confirmation.typo")).getProblem())
                .isEqualTo("There is no rule `confirmation.typo` in the ledger. Waiting for confirmation: "
                        + "`confirmation.transaction_id`, `confirmation.card_last4_only`.");
        assertThat(review(RuleReview.Request.builder().ruleKey("payment.max_attempts")).getProblem())
                .isEqualTo("`payment.max_attempts` isn't waiting for confirmation: it is current.");
        assertThat(review(RuleReview.Request.builder()).getProblem()).startsWith("Say which rule: `/gatemarshal confirm <rule key>`.");
        assertThat(review(RuleReview.Request.builder().allRules(true).statement("x")).getProblem())
                .startsWith("Reword one rule at a time");
        RuleReview.Outcome otherPr = RuleReview.apply(ledger.get("ledger.json"), RuleReview.Request.builder()
                .pullRequestUrl("https://github.com/sudharsan-g/payment-service/pull/99").allRules(true).by("x")
                .on(LocalDate.of(2027, 1, 8)).build(), p -> Optional.empty());
        assertThat(otherPr.getProblem()).startsWith("This PR isn't in the ledger");
    }
}
