package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.CheckRunConclusion;

class EvidenceGuardTests {

    static final String CONTROLLER = """
            package com.shopflow.payment;

            @RestController
            public class PaymentController {

                @PostMapping
                public PaymentResult pay(@RequestBody Order order) {
                    return PaymentResult.of(payments.pay(order), order);
                }
            }
            """;
    static final String STORY = """
            Show payment details on the order confirmation page
            Owner: Arjun Mehta (Developer, Payments squad).
            Rules:
            - The confirmation page shows the last 4 digits of the card.
            - The confirmation page shows the transaction ID.
            """;
    static final String CONTRACT = "Contract between checkout-service and payment-service: POST /payments returns only the payment status.";

    static EvidenceGuard.Sources sources(String story) {
        Map<String, String> files = Map.of("src/main/java/com/shopflow/payment/PaymentController.java", CONTROLLER);
        return EvidenceGuard.Sources.builder()
                .storyText(story)
                .ledgerStatement(CONTRACT)
                .files(path -> Optional.ofNullable(files.get(path)))
                .build();
    }

    static String drift(String type, String quote, String snippet, int start, int end) {
        String code = snippet == null ? "null" : """
                {"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":%d,"line_end":%d,"snippet":%s}"""
                .formatted(start, end, json(snippet));
        return """
                {"type":"%s","rule_key":null,"title":"T-%s","story_quote":%s,"code_ref":%s,"explanation":"e","confidence":"high"}"""
                .formatted(type, type, quote == null ? "null" : json(quote), code);
    }

    static DriftResult result(String verdict, boolean vague, String drifts, String matches) {
        return DriftResult.parse("""
                {"verdict":"%s","summary":"s","story":{"key":"PAY-12","title":"t"},
                 "vague_story":{"is_vague":%s,"reason":%s,"questions":[]},
                 "rules":[],"matches":[%s],"drifts":[%s],"release_note":"r"}"""
                .formatted(verdict, vague, vague ? "\"no rule\"" : "null", matches, drifts));
    }

    static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    @Test
    void rulesWithoutTheirCodeAreMarkedSoTheLedgerSkipsThem() {
        String rules = """
                {"verdict":"no_drift","summary":"s","story":{"key":"PAY-12","title":"t"},"drifts":[],"matches":[],"rules":[
                 {"key":"contract.post_payments_returns_status","statement":"a","status":"changed","story_quote":null,
                  "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":1,"line_end":1,
                   "snippet":"return PaymentResult.of(payments.pay(order), order);"}},
                 {"key":"payment.made_up","statement":"b","status":"added","story_quote":null,
                  "code_ref":{"file":"src/main/java/com/shopflow/payment/PaymentController.java","line_start":3,"line_end":3,"snippet":"int limit = 7;"}},
                 {"key":"payment.no_code","statement":"c","status":"added","story_quote":null,"code_ref":null},
                 {"key":"payment.gone","statement":"d","status":"removed","story_quote":null,"code_ref":null}]}""";
        var out = EvidenceGuard.apply(DriftResult.parse(rules), sources(STORY));
        var checked = out.getResult().getRules();
        assertThat(checked.get(0).getUnverifiedReason()).isNull();
        assertThat(checked.get(0).getCodeRef().getLineStart()).isEqualTo(8);
        assertThat(checked.get(1).getUnverifiedReason()).contains("not in");
        assertThat(checked.get(2).getUnverifiedReason()).isEqualTo("the rule has no code reference");
        assertThat(checked.get(3).getUnverifiedReason()).isNull();
        assertThat(out.getUnverifiedRules()).isEqualTo(2);
        assertThat(out.getSummary()).contains("2 rules without verified code");
    }

    @Test
    void realEvidenceIsKeptAndWrongLinesAreCorrected() {
        String snippet = "@PostMapping\npublic PaymentResult pay(@RequestBody Order order) {";
        var out = EvidenceGuard.apply(result("drift", false, drift("extra", null, snippet, 2, 3), ""), sources(STORY));

        assertThat(out.getVerifiedDrifts()).isEqualTo(1);
        assertThat(out.getCorrectedRefs()).isEqualTo(1);
        DriftResult.CodeRef ref = out.getResult().getDrifts().get(0).getCodeRef();
        assertThat(ref.getLineStart()).isEqualTo(6);
        assertThat(ref.getLineEnd()).isEqualTo(7);
        assertThat(out.getResult().getVerdict()).isEqualTo("drift");
    }

    @Test
    void numberPrefixesAndIndentDoNotMatter() {
        String snippet = "  6|     @PostMapping\n  7|     public PaymentResult pay(@RequestBody Order order) {";
        var out = EvidenceGuard.apply(result("drift", false, drift("extra", null, snippet, 6, 7), ""), sources(STORY));

        assertThat(out.getVerifiedDrifts()).isEqualTo(1);
        assertThat(out.getCorrectedRefs()).isZero();
    }

    @Test
    void madeUpCodeIsUnverifiedAndTheCheckTurnsNeutral() {
        String snippet = "return PaymentStatus.PAID; // retried forever";
        var out = EvidenceGuard.apply(result("drift", false, drift("extra", null, snippet, 8, 8), ""), sources(STORY));
        DriftResult checked = out.getResult();

        assertThat(checked.getDrifts()).isEmpty();
        assertThat(checked.getUnverifiedDrifts()).singleElement()
                .satisfies(u -> assertThat(u.getReason()).isEqualTo("the quoted code is not in "
                        + "src/main/java/com/shopflow/payment/PaymentController.java at this commit"));
        assertThat(checked.getVerdict()).isEqualTo(DriftResult.UNVERIFIED);
        assertThat(DriftReport.conclusion(checked)).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(DriftReport.title(checked, "PAY-12")).isEqualTo("Could not verify the drifts from PAY-12");
    }

    @Test
    void aQuoteMustBeInTheStoryOrALedgerRule() {
        String drifts = String.join(",",
                drift("missing", "The confirmation page shows the transaction ID.", null, 0, 0),
                drift("missing", "Customers can pay in instalments.", null, 0, 0),
                drift("missing", "POST /payments returns only the payment status", null, 0, 0));
        var out = EvidenceGuard.apply(result("drift", false, drifts, ""), sources(STORY));

        assertThat(out.getResult().getDrifts()).extracting(DriftResult.Drift::getStoryQuote)
                .containsExactly("The confirmation page shows the transaction ID.", "POST /payments returns only the payment status");
        assertThat(out.getResult().getUnverifiedDrifts()).singleElement()
                .satisfies(u -> assertThat(u.getReason()).isEqualTo("the quoted words are not in the story"));
        assertThat(out.getResult().getVerdict()).isEqualTo("drift");
    }

    @Test
    void quotesSurviveBulletsCurlyQuotesCaseAndEllipsis() {
        String story = "Rules:\n- Orders over 50,000 wait for the manager’s approval.\n- Until then the status is AWAITING_APPROVAL.";
        String source = EvidenceGuard.normalizeText(story);

        assertThat(EvidenceGuard.quoteFound("\"orders over 50,000 wait for the manager's approval\"", source)).isTrue();
        assertThat(EvidenceGuard.quoteFound("Rules: Orders over 50,000 wait for the manager's approval. Until then", source)).isTrue();
        assertThat(EvidenceGuard.quoteFound("Orders over 50,000 … the status is AWAITING_APPROVAL", source)).isTrue();
        assertThat(EvidenceGuard.quoteFound("the status is AWAITING_APPROVAL ... Orders over 50,000", source)).isFalse();
        assertThat(EvidenceGuard.quoteFound("Orders over 40,000 wait", source)).isFalse();
    }

    @Test
    void aChangedDriftNeedsBothAQuoteAndCode() {
        String drifts = drift("changed", null, "@PostMapping", 6, 6);
        var out = EvidenceGuard.apply(result("drift", false, drifts, ""), sources(STORY));

        assertThat(out.getResult().getUnverifiedDrifts()).singleElement()
                .satisfies(u -> assertThat(u.getReason()).isEqualTo("no story quote for a changed drift"));
    }

    @Test
    void codeInAFileNotInTheCommitIsUnverified() {
        String drift = drift("extra", null, "x", 1, 1).replace("PaymentController.java", "Gone.java");
        var out = EvidenceGuard.apply(result("drift", false, drift, ""), sources(STORY));

        assertThat(out.getResult().getUnverifiedDrifts()).singleElement().satisfies(u -> assertThat(u.getReason())
                .isEqualTo("src/main/java/com/shopflow/payment/Gone.java is not in this commit"));
    }

    @Test
    void matchesWithBadEvidenceAreDropped() {
        String good = """
                {"rule_key":null,"story_quote":"shows the last 4 digits of the card","code_ref":null,"explanation":"ok"}""";
        String bad = """
                {"rule_key":null,"story_quote":"refunds are instant","code_ref":null,"explanation":"made up"}""";
        var out = EvidenceGuard.apply(result("no_drift", false, "", good + "," + bad), sources(STORY));

        assertThat(out.getDroppedMatches()).isEqualTo(1);
        assertThat(out.getResult().getMatches()).hasSize(1);
        assertThat(out.getResult().getVerdict()).isEqualTo("no_drift");
    }

    @Test
    void aVagueStoryCannotPass() {
        var out = EvidenceGuard.apply(result("no_drift", true, "", ""), sources("Make checkout faster."));

        assertThat(out.getResult().getVerdict()).isEqualTo(DriftResult.NEEDS_CLARIFICATION);
        assertThat(DriftReport.conclusion(out.getResult())).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(out.getSummary()).contains("needs_clarification (vague story)");
    }

    @Test
    void withoutStoryTextNothingPassesAndQuotesCannotBeChecked() {
        var passed = EvidenceGuard.apply(result("no_drift", false, "", ""), sources(null));
        assertThat(passed.getResult().getVerdict()).isEqualTo(DriftResult.NO_STORY);

        var quoted = EvidenceGuard.apply(result("drift", false,
                drift("missing", "The confirmation page shows the transaction ID.", null, 0, 0), ""), sources(null));
        assertThat(quoted.getResult().getUnverifiedDrifts()).singleElement().satisfies(u -> assertThat(u.getReason())
                .isEqualTo("there is no story text to check the quote against"));

        var ledger = EvidenceGuard.apply(result("drift", false,
                drift("missing", "POST /payments returns only the payment status", null, 0, 0), ""), sources(null));
        assertThat(ledger.getResult().getDrifts()).hasSize(1);
    }

    @Test
    void theCommentListsWhatWasNotCounted() {
        String drifts = String.join(",", drift("extra", null, "@PostMapping", 6, 6),
                drift("missing", "Refunds are instant.", null, 0, 0));
        DriftResult checked = EvidenceGuard.apply(result("drift", false, drifts, ""), sources(STORY)).getResult();
        DriftReport.Context ctx = DriftReport.Context.builder()
                .repo(com.gatemarshal.github.dto.RepoRefDto.builder().owner("o").name("payment-service").installationId(1).build())
                .pullRequestNumber(11).headSha("4d867dbef0335d241ee8030ee88e91b3d6f4b0f4").storyKey("PAY-12")
                .checkerDescription("Claude").build();

        assertThat(DriftReport.title(checked, "PAY-12")).isEqualTo("1 drift from PAY-12");
        assertThat(DriftReport.comment(checked, ctx))
                .contains("Not counted: GateMarshal could not verify 1 finding")
                .contains("**T-missing** (Missing (story asks, code doesn't do)): the quoted words are not in the story.");
        assertThat(DriftReport.checkRun(checked, ctx).getSummary()).contains("1 possible drift was left out");
    }
}
