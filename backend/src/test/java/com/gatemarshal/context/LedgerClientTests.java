package com.gatemarshal.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.api.GitHubApiException;
import com.gatemarshal.github.api.GitHubClient;

class LedgerClientTests {

    private static final String LEDGER = """
            {"version":1,"rules":[
              {"key":"checkout.stock_reserved_at_add_to_cart","statement":"Stock is reserved at add to cart.",
               "service":"checkout-service","story_key":"CHK-9","status":"current",
               "code_ref":{"file":"src/main/java/com/shopflow/checkout/CartService.java","line_start":40,"line_end":52}},
              {"key":"checkout.stock_reserved_at_purchase","statement":"Old rule.","service":"checkout-service",
               "story_key":"CHK-3","status":"superseded"},
              {"key":"payment.max_attempts","statement":"At most 3 attempts.","service":"payment-service","story_key":"PAY-7"},
              {"key":"checkout.payment_status_response","statement":"Checkout reads POST /payments as a plain status string.",
               "service":"checkout-service","services":["checkout-service","payment-service"],"story_key":"CHK-11","status":"current"}
            ]}""";

    @Test
    void readsCurrentRulesOfOneService() {
        GitHubClient github = mock(GitHubClient.class);
        when(github.getFileContent(any(), eq("ledger.json"), eq("main"))).thenReturn(Optional.of(LEDGER));

        var rules = new LedgerClient(github, "sudharsan-g/gatemarshal-ledger", "main").currentRules("checkout-service", 7);

        assertThat(rules).hasSize(2);
        assertThat(rules).first().satisfies(r -> {
            assertThat(r.getKey()).isEqualTo("checkout.stock_reserved_at_add_to_cart");
            assertThat(r.getStoryKey()).isEqualTo("CHK-9");
            assertThat(r.getCodeFile()).endsWith("CartService.java");
        });
    }

    @Test
    void aContractRuleReachesPrsOnEitherSide() {
        GitHubClient github = mock(GitHubClient.class);
        when(github.getFileContent(any(), eq("ledger.json"), eq("main"))).thenReturn(Optional.of(LEDGER));

        var rules = new LedgerClient(github, "sudharsan-g/gatemarshal-ledger", "main").currentRules("payment-service", 7);

        assertThat(rules).extracting(LedgerRuleDto::getKey).containsExactly("payment.max_attempts", "checkout.payment_status_response");
        assertThat(rules.get(1).getServices()).containsExactly("checkout-service", "payment-service");
    }

    @Test
    void missingOrUnreadableLedgerMeansNoRules() {
        GitHubClient github = mock(GitHubClient.class);
        when(github.getFileContent(any(), eq("ledger.json"), eq("main")))
                .thenReturn(Optional.empty())
                .thenThrow(new GitHubApiException("not installed", 404, null));
        LedgerClient ledger = new LedgerClient(github, "sudharsan-g/gatemarshal-ledger", "main");

        assertThat(ledger.currentRules("checkout-service", 7)).isEmpty();
        assertThat(ledger.currentRules("checkout-service", 7)).isEmpty();
    }

    @Test
    void withoutALedgerRepoNothingIsRead() {
        GitHubClient github = mock(GitHubClient.class);

        assertThat(new LedgerClient(github, "", "main").currentRules("checkout-service", 7)).isEmpty();
        verifyNoInteractions(github);
    }
}
