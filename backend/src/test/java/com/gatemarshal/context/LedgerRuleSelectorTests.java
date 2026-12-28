package com.gatemarshal.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class LedgerRuleSelectorTests {

    private static LedgerRuleDto rule(String key, String statement, String storyKey, String file) {
        return LedgerRuleDto.builder().key(key).statement(statement).service("checkout-service").storyKey(storyKey).codeFile(file).build();
    }

    private static final LedgerRuleDto STOCK = rule("checkout.stock_reserved_at_add_to_cart",
            "Stock is reserved for 15 minutes when a product is added to the cart.", "CHK-9",
            "src/main/java/com/shopflow/checkout/CartService.java");
    private static final LedgerRuleDto CONTRACT = rule("checkout.payment_status_response",
            "Checkout reads the payment result as a plain status string.", "CHK-11",
            "src/main/java/com/shopflow/checkout/HttpPaymentClient.java");
    private static final LedgerRuleDto LOYALTY = rule("checkout.loyalty_points_rate",
            "Customers earn 1 loyalty point per 100 rupees.", "CHK-6", "src/main/java/com/shopflow/checkout/LoyaltyService.java");

    @Test
    void smallServiceSendsEveryRule() {
        List<LedgerRuleDto> all = List.of(STOCK, CONTRACT, LOYALTY);

        assertThat(LedgerRuleSelector.select(all, Set.of(), "anything", 40)).containsExactly(STOCK, CONTRACT, LOYALTY);
    }

    @Test
    void bigServiceSendsRulesInChangedFilesOrSharingTerms() {
        List<LedgerRuleDto> all = new ArrayList<>(List.of(STOCK, CONTRACT, LOYALTY));

        List<LedgerRuleDto> chosen = LedgerRuleSelector.select(all,
                Set.of("src/main/java/com/shopflow/checkout/HttpPaymentClient.java"),
                "CHK-14: Speed up add to cart. Adding a product to the cart responds within 200 ms.", 2);

        assertThat(chosen).containsExactly(STOCK, CONTRACT);
    }

    @Test
    void bigServiceAlwaysSendsCrossServiceContracts() {
        LedgerRuleDto contract = LedgerRuleDto.builder().key("checkout.payment_status_response").statement("Plain status string.")
                .service("checkout-service").boundService("checkout-service").boundService("payment-service").storyKey("CHK-11").build();

        assertThat(LedgerRuleSelector.select(List.of(LOYALTY, contract), Set.of(), "unrelated words", 1)).containsExactly(contract);
    }

    @Test
    void rulesAreNeverPickedByStoryKey() {
        List<LedgerRuleDto> all = List.of(STOCK, CONTRACT, LOYALTY);

        assertThat(LedgerRuleSelector.select(all, Set.of(), "CHK-6 CHK-9 CHK-11", 2)).isEmpty();
    }

    @Test
    void termsDropShortAndCommonWordsAndPlurals() {
        assertThat(LedgerRuleSelector.terms("The refunds must be approved for orders over 5,000"))
                .containsExactlyInAnyOrder("refund", "approved", "order", "over");
    }

    @Test
    void theLedgerBlockStaysWithinItsBudgetKeepingTheMostRelatedRules() {
        List<LedgerRuleDto> all = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            all.add(rule("checkout.filler_" + i, "Something about receipts and printing number " + i + ".", "CHK-" + i, null));
        }
        LedgerRuleDto inFile = rule("checkout.discount_cap", "Discounts never exceed 2,000.", "CHK-10", "src/Discount.java");
        LedgerRuleDto contract = LedgerRuleDto.builder().key("checkout.payment_status_response").statement("Plain status string.")
                .service("checkout-service").boundService("checkout-service").boundService("payment-service").storyKey("CHK-11").build();
        all.add(3, contract);
        all.add(20, inFile);
        int budget = LedgerRuleSelector.size(inFile) + LedgerRuleSelector.size(contract) + LedgerRuleSelector.size(all.get(0)) + 10;

        List<LedgerRuleDto> sent = LedgerRuleSelector.select(all, List.of("src/Discount.java"), "receipts", 5, budget);

        assertThat(sent).contains(inFile, contract).hasSize(3);
        assertThat(sent.indexOf(contract)).isLessThan(sent.indexOf(inFile));
        assertThat(LedgerRuleSelector.select(all, List.of(), "receipts", 5, Integer.MAX_VALUE)).hasSize(31);
    }
}
