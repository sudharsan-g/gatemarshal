package com.gatemarshal.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.baseline.BaselineDto;
import com.gatemarshal.baseline.BaselineRuleDto;
import com.gatemarshal.context.LedgerClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BaselineUpdateTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ISSUE = "https://github.com/sudharsan-g/inventory-service/issues/1";
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static String ledger() {
        try (InputStream in = BaselineUpdateTests.class.getResourceAsStream("/ledger/ledger.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BaselineRuleDto rule(String key, String statement) {
        return BaselineRuleDto.builder().key(key).statement(statement).service("inventory-service")
                .file("src/main/java/com/shopflow/inventory/StockService.java").startLine(4).endLine(6).quote("q")
                .snippet("    static final int LOW_STOCK = 5;").build();
    }

    private static BaselineUpdate.Outcome read(String ledgerJson, BaselineRuleDto... rules) {
        BaselineDto.BaselineDtoBuilder b = BaselineDto.builder().service("inventory-service").commit(SHA)
                .repoUrl("https://github.com/sudharsan-g/inventory-service").summary("Keeps stock counts.").filesRead(3);
        for (BaselineRuleDto r : rules) {
            b.rule(r);
        }
        return BaselineUpdate.apply(ledgerJson, BaselineUpdate.Input.builder().baseline(b.build()).issueUrl(ISSUE)
                .techLead("@meera").on(LocalDate.of(2027, 1, 12)).build());
    }

    @Test
    void aNewServiceGoesInWithItsRulesAwaitingConfirmation() {
        BaselineUpdate.Outcome out = read(ledger(), rule("inventory.low_stock", "Stock of 5 units or fewer is low."));

        assertThat(out.getProblem()).isNull();
        LedgerChangeDto change = out.getChange();
        assertThat(change.getMessage()).isEqualTo("inventory-service: baseline read from 0123456, 1 rule awaiting confirmation");
        assertThat(change.getFiles()).containsKeys("ledger.json", "services/inventory-service.md", "rules/inventory.low_stock.md");
        JsonNode index = JSON.readTree(change.getFiles().get("ledger.json"));
        JsonNode rule = LedgerRenderer.find(index.path("rules"), "inventory.low_stock");
        assertThat(rule.path("status").asString()).isEqualTo("awaiting_confirmation");
        assertThat(rule.path("source").asString()).isEqualTo("baseline");
        assertThat(rule.has("story_key")).isFalse();
        assertThat(rule.path("code_ref").path("url").asString())
                .isEqualTo("https://github.com/sudharsan-g/inventory-service/blob/" + SHA
                        + "/src/main/java/com/shopflow/inventory/StockService.java#L4-L6");
        JsonNode service = LedgerRenderer.findService(index.path("services"), "inventory-service");
        assertThat(service.path("baseline").path("issue_url").asString()).isEqualTo(ISSUE);
        assertThat(service.path("tech_lead").asString()).isEqualTo("@meera");
        assertThat(service.path("rules")).isEmpty();
        // Drift checks use none of it until it is confirmed.
        assertThat(LedgerClient.parse(change.getFiles().get("ledger.json"), "inventory-service")).isEmpty();

        assertThat(change.getFiles().get("rules/inventory.low_stock.md"))
                .contains("**Awaiting confirmation** (from the baseline read on 2027-01-12): Stock of 5 units or fewer is low.")
                .contains("- Recorded from: the day-one baseline, read from the code on 2027-01-12")
                .contains("- Baseline, read on 2027-01-12 (awaiting_confirmation)")
                .contains("static final int LOW_STOCK = 5;");
        assertThat(change.getFiles().get("services/inventory-service.md"))
                .contains("- Squad: not set · Tech lead: @meera")
                .contains("read from the code on 2027-01-12 at `0123456` (3 files)").contains("(" + ISSUE + ")")
                .contains("## Awaiting confirmation");
    }

    @Test
    void aServiceWithHistoryIsNotReadAgain() {
        String ledgerJson = ledger();
        assertThat(BaselineUpdate.refusal(ledgerJson, "payment-service")).contains("already in the ledger");
        assertThat(BaselineUpdate.refusal(ledgerJson, "inventory-service")).isNull();
        assertThat(BaselineUpdate.otherServices(ledgerJson, "inventory-service")).containsKeys("payment-service", "checkout-service");
    }

    @Test
    void confirmingOnTheIssueMakesTheRuleCurrentAndReadingAgainKeepsIt() {
        String first = read(ledger(), rule("inventory.low_stock", "Low at 5."), rule("inventory.reorder", "Reorder 20.")).getChange()
                .getFiles().get("ledger.json");
        assertThat(RuleReview.waitingOn(first, ISSUE)).isEqualTo(2);

        RuleReview.Outcome confirmed = RuleReview.apply(first, RuleReview.Request.builder().pullRequestUrl(ISSUE)
                .ruleKey("inventory.low_stock").by("meera").on(LocalDate.of(2027, 1, 13)).build(), p -> Optional.empty());
        assertThat(confirmed.getProblem()).isNull();
        assertThat(confirmed.getChange().getMessage()).isEqualTo("inventory-service's baseline: rule inventory.low_stock confirmed by @meera");
        assertThat(confirmed.getChange().getFiles()).doesNotContainKey("stories/null.md");
        String afterConfirm = confirmed.getChange().getFiles().get("ledger.json");
        assertThat(LedgerClient.parse(afterConfirm, "inventory-service")).extracting(r -> r.getKey()).containsExactly("inventory.low_stock");
        assertThat(RuleReview.waitingOn(afterConfirm, ISSUE)).isEqualTo(1);
        assertThat(confirmed.getChange().getFiles().get("rules/inventory.low_stock.md"))
                .contains("**Current rule** (current, from the baseline read on 2027-01-12)").contains("- Confirmed by @meera on 2027-01-13");

        BaselineUpdate.Outcome again = read(afterConfirm, rule("inventory.reorder", "Reorder at 25."));
        assertThat(again.getKeptRules()).containsExactly("inventory.low_stock");
        JsonNode index = JSON.readTree(again.getChange().getFiles().get("ledger.json"));
        assertThat(LedgerRenderer.find(index.path("rules"), "inventory.low_stock").path("status").asString()).isEqualTo("current");
        assertThat(LedgerRenderer.find(index.path("rules"), "inventory.reorder").path("statement").asString()).isEqualTo("Reorder at 25.");
        long reorders = 0;
        for (JsonNode r : index.path("rules")) {
            reorders += "inventory.reorder".equals(r.path("key").asString()) ? 1 : 0;
        }
        assertThat(reorders).isEqualTo(1);
    }

    @Test
    void aRuleFromAStoryIsNotDecidedOnTheBaselineIssue() {
        String first = read(ledger(), rule("inventory.low_stock", "Low at 5.")).getChange().getFiles().get("ledger.json");
        RuleReview.Outcome out = RuleReview.apply(first, RuleReview.Request.builder().pullRequestUrl(ISSUE)
                .ruleKey("payment.max_attempts").by("meera").on(LocalDate.of(2027, 1, 13)).build(), p -> Optional.empty());
        assertThat(out.getProblem()).contains("isn't waiting for confirmation");
    }
}
