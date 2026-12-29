package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.ledger.RuleMatcher;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.StorySummaryDto;

/**
 * A drift on a rule an earlier story set names that story (T28, scenario S02): the "faster
 * checkout" PR drops PAY-8's manager approval for orders over 50,000.
 */
class LedgerOriginTests {

    private final DriftStateCodec codec = new DriftStateCodec("webhook-secret");

    private static String ledger() {
        try (InputStream in = LedgerOriginTests.class.getResourceAsStream("/dashboard/ledger.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DriftResult fasterCheckout() throws IOException {
        return DriftResult.parse(Files.readString(Path.of("../prompts/samples/needs-clarification.payment-faster-checkout.json")));
    }

    @Test
    void aDriftOnAnEarlierRuleNamesTheStoryThatSetIt() throws IOException {
        List<DriftCheckState.LedgerOrigin> origins = RuleMatcher.origins(fasterCheckout().getDrifts(), ledger(), "PAY-10",
                "payment-service");
        // payment.manager_approval is the ledger's payment.manager_approval_over_50000; card_verification is
        // too loose a match for payment.verified_card_only, so it gets no origin rather than a guess.
        assertThat(origins).hasSize(1);
        DriftCheckState.LedgerOrigin o = origins.get(0);
        assertThat(o.getRuleKey()).isEqualTo("payment.manager_approval");
        assertThat(o.getStoryKey()).isEqualTo("PAY-8");
        assertThat(o.getSprint()).isEqualTo(6);
        assertThat(o.getStatement()).contains("over 50,000", "manager approves");
    }

    @Test
    void aRuleThisStorySetIsNotAnEarlierRule() throws IOException {
        assertThat(RuleMatcher.origins(fasterCheckout().getDrifts(), ledger(), "PAY-8", "payment-service")).isEmpty();
        assertThat(RuleMatcher.origins(fasterCheckout().getDrifts(), null, "PAY-10", "payment-service")).isEmpty();
    }

    @Test
    void aNarrowerDriftKeyIsANewRuleNotTheBroaderLedgerRule() {
        // Scenario S04 (REF-12): payment.refund_payout_approver is new; only payment.refund_payout is REF-9's.
        tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
        List<DriftResult.Drift> drifts = List.of(
                new DriftResult.Drift(json.readTree("{\"rule_key\":\"payment.refund_payout\"}")),
                new DriftResult.Drift(json.readTree("{\"rule_key\":\"payment.refund_payout_approver\"}")));

        assertThat(RuleMatcher.origins(drifts, ledger(), "REF-12", "payment-service"))
                .extracting(DriftCheckState.LedgerOrigin::getRuleKey, DriftCheckState.LedgerOrigin::getStoryKey)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("payment.refund_payout", "REF-9"));
    }

    @Test
    void anotherServicesRuleIsNotMatchedLoosely() throws IOException {
        assertThat(RuleMatcher.origins(fasterCheckout().getDrifts(), ledger(), "PAY-10", "refund-service")).isEmpty();
    }

    @Test
    void theCheckAndCommentShowTheEarlierStory() throws IOException {
        DriftCheckState state = Pay12Fixture.state().toBuilder().storyKey("PAY-10").result(fasterCheckout())
                .clearNewRules().clearRuleDecisions().clearAcceptances()
                .ledgerOrigins(RuleMatcher.origins(fasterCheckout().getDrifts(), ledger(), "PAY-10", "payment-service")).build();

        CheckRunRequestDto check = DriftReport.checkRun(state, Pay12Fixture.REPO, 10);
        assertThat(check.getSummary()).contains("Manager approval removed for orders over 50,000")
                .contains("breaks PAY-8's ledger rule `payment.manager_approval`");

        String comment = codec.commentBody(state, Pay12Fixture.REPO, 10);
        assertThat(comment).contains("**Ledger rule:** `payment.manager_approval`, set by PAY-8 in sprint 6 and still current:")
                .contains("> An order over 50,000 is not charged until a manager approves it");

        // Kept in the signed state, so an accept later re-renders the same lines.
        DriftCheckState read = codec.read(comment).orElseThrow();
        assertThat(read.getLedgerOrigins()).containsExactlyElementsOf(state.getLedgerOrigins());
        assertThat(DriftReport.checkRun(read, Pay12Fixture.REPO, 10).getSummary()).contains("breaks PAY-8's ledger rule");
    }

    @Test
    void aRuleASiblingSetIsMarkedWithTheEpic() throws IOException {
        List<DriftCheckState.LedgerOrigin> origins = RuleMatcher.origins(fasterCheckout().getDrifts(), ledger(), "PAY-10",
                "payment-service");
        StoryDto sibling = StoryDto.builder().key("PAY-10").epicKey("PAY-6")
                .sibling(StorySummaryDto.builder().key("PAY-8").build()).build();
        StoryDto unrelated = StoryDto.builder().key("PAY-10").epicKey("PAY-5")
                .sibling(StorySummaryDto.builder().key("PAY-7").build()).build();

        List<DriftCheckState.LedgerOrigin> marked = DriftCheckState.LedgerOrigin.markSiblings(origins, sibling);
        assertThat(marked).singleElement().extracting(DriftCheckState.LedgerOrigin::getEpicKey).isEqualTo("PAY-6");
        assertThat(DriftCheckState.LedgerOrigin.markSiblings(origins, unrelated)).singleElement()
                .extracting(DriftCheckState.LedgerOrigin::getEpicKey).isNull();
        assertThat(DriftCheckState.LedgerOrigin.markSiblings(origins, null)).isSameAs(origins);

        DriftCheckState state = Pay12Fixture.state().toBuilder().storyKey("PAY-10").result(fasterCheckout())
                .clearNewRules().clearRuleDecisions().clearAcceptances().ledgerOrigins(marked).build();
        assertThat(DriftReport.checkRun(state, Pay12Fixture.REPO, 10).getSummary())
                .contains("conflicts with sibling PAY-8's ledger rule `payment.manager_approval`");
        String comment = codec.commentBody(state, Pay12Fixture.REPO, 10);
        assertThat(comment).contains("set by PAY-8 (a sibling story in epic PAY-6) in sprint 6 and still current:");
        assertThat(codec.read(comment).orElseThrow().getLedgerOrigins()).containsExactlyElementsOf(marked);
    }
}
