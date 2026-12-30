package com.gatemarshal.baseline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class BaselineReaderTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SERVICE = """
            package com.shopflow.inventory;

            public class StockService {
                static final int LOW_STOCK = 5;

                public boolean isLow(int units) {
                    return units <= LOW_STOCK;
                }
            }""";

    private BaselineDto verify(String rules, Set<String> taken) {
        BaselineDto.BaselineDtoBuilder out = BaselineDto.builder().service("inventory-service");
        BaselineReader.verify(JSON.readTree(rules), Map.of("src/main/java/com/shopflow/inventory/StockService.java", SERVICE),
                "inventory-service", Set.of("checkout-service"), taken, out);
        return out.build();
    }

    @Test
    void picksMainCodeBeforeConfigAndLeavesOutTestsAndBuildOutput() {
        Map<String, Long> all = new LinkedHashMap<>();
        all.put("README.md", 10L);
        all.put("pom.xml", 10L);
        all.put("src/main/resources/application.yml", 10L);
        all.put("src/main/java/a/StockService.java", 10L);
        all.put("src/test/java/a/StockServiceTest.java", 10L);
        all.put("src/main/java/a/StockServiceIT.java", 10L);
        all.put("target/classes/a/X.java", 10L);
        all.put(".github/workflows/ci.yml", 10L);
        all.put("db/schema.sql", 10L);
        List<String> picked = new ArrayList<>();
        List<String> notRead = new ArrayList<>();

        BaselineReader.pick(all, picked, notRead);

        assertThat(picked).containsExactly("src/main/java/a/StockService.java", "db/schema.sql", "src/main/resources/application.yml");
        assertThat(notRead).isEmpty();
    }

    @Test
    void keepsARuleWhoseQuoteIsInItsLines() {
        BaselineDto b = verify("""
                [{"key":"inventory.low_stock","statement":"Stock of 5 units or fewer is low.","binds":["inventory-service"],
                  "file":"src/main/java/com/shopflow/inventory/StockService.java","start_line":4,"end_line":8,
                  "quote":"return units <= LOW_STOCK;"}]""", Set.of());

        assertThat(b.getDropped()).isEmpty();
        BaselineRuleDto rule = b.getRules().get(0);
        assertThat(rule.getKey()).isEqualTo("inventory.low_stock");
        assertThat(rule.getStartLine()).isEqualTo(4);
        assertThat(rule.getEndLine()).isEqualTo(8);
        assertThat(rule.getSnippet()).startsWith("    static final int LOW_STOCK = 5;").contains("return units <= LOW_STOCK;");
        assertThat(rule.getServices()).containsExactly("inventory-service");
    }

    @Test
    void correctsTheLinesWhenTheQuoteIsElsewhereInTheFile() {
        BaselineDto b = verify("""
                [{"key":"inventory.low_stock","statement":"Stock of 5 units or fewer is low.","binds":[],
                  "file":"src/main/java/com/shopflow/inventory/StockService.java","start_line":1,"end_line":2,
                  "quote":"static final int LOW_STOCK = 5;"}]""", Set.of());

        assertThat(b.getRules().get(0).getStartLine()).isEqualTo(4);
        assertThat(b.getRules().get(0).getEndLine()).isEqualTo(4);
    }

    @Test
    void dropsRulesThatDoNotHoldUpAgainstTheCode() {
        BaselineDto b = verify("""
                [{"key":"inventory.made_up","statement":"Orders over 10 units need approval.","binds":[],
                  "file":"src/main/java/com/shopflow/inventory/StockService.java","start_line":4,"end_line":8,
                  "quote":"if (units > 10) approve();"},
                 {"key":"inventory.elsewhere","statement":"Something.","binds":[],
                  "file":"src/main/java/com/shopflow/inventory/Other.java","start_line":1,"end_line":1,"quote":"x"}]""", Set.of());

        assertThat(b.getRules()).isEmpty();
        assertThat(b.getDropped()).containsExactly(
                "inventory.made_up: the quote is not in src/main/java/com/shopflow/inventory/StockService.java",
                "inventory.elsewhere: cites src/main/java/com/shopflow/inventory/Other.java, which was not read");
    }

    @Test
    void keysGetTheServicePrefixAndNeverClashWithTheLedger() {
        BaselineDto b = verify("""
                [{"key":"Low Stock","statement":"Low at 5.","binds":["checkout-service","shipping-service"],
                  "file":"src/main/java/com/shopflow/inventory/StockService.java","start_line":4,"end_line":4,
                  "quote":"static final int LOW_STOCK = 5;"},
                 {"key":"contract.stock_check","statement":"Checkout asks if stock is low.","binds":["checkout-service"],
                  "file":"src/main/java/com/shopflow/inventory/StockService.java","start_line":6,"end_line":8,
                  "quote":"public boolean isLow(int units) {"}]""", Set.of("inventory.low_stock"));

        assertThat(b.getRules()).extracting(BaselineRuleDto::getKey).containsExactly("inventory.low_stock_2", "contract.stock_check");
        assertThat(b.getRules().get(0).getServices()).containsExactly("inventory-service", "checkout-service");
    }

    @Test
    void keyPrefixIsTheServiceNameWithoutService() {
        assertThat(BaselineReader.keyPrefix("payment-service")).isEqualTo("payment");
        assertThat(BaselineReader.keyPrefix("order_api")).isEqualTo("order_api");
        assertThat(BaselineReader.cleanKey("checkout.loyalty", "payment")).isEqualTo("payment.loyalty");
    }

    @Test
    void thePromptNumbersEachLineAndNamesTheOtherServices() {
        BaselinePrompt prompt = new BaselinePrompt("prompts");
        String user = prompt.user("inventory-service", "inventory", Map.of("checkout-service", "Prices the cart."),
                Map.of("src/A.java", "class A {\n}"), List.of("src/Big.java"));

        assertThat(prompt.getSystem()).contains("What a rule is").doesNotContain("{{");
        assertThat(user).contains("<service name=\"inventory-service\" key_prefix=\"inventory\">")
                .contains("- checkout-service: Prices the cart.").contains("<file path=\"src/A.java\">\n1| class A {\n2| }\n</file>")
                .contains("src/Big.java").doesNotContain("{{");
        assertThat(prompt.getSchema().path("required").toString()).contains("rules");
    }
}
