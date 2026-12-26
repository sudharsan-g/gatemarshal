package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;

/**
 * One real drift check against the Claude API. Runs only when GATEMARSHAL_CLAUDE_LIVE=1 and
 * ANTHROPIC_API_KEY is set; it costs a few cents per run.
 */
@EnabledIfEnvironmentVariable(named = "GATEMARSHAL_CLAUDE_LIVE", matches = "1")
class ClaudeDriftCheckerLiveTests {

    @Test
    void findsTheLostRetryLimit() {
        ClaudeDriftChecker checker = new ClaudeDriftChecker(new ClaudeClient(System.getenv("ANTHROPIC_API_KEY"),
                "https://api.anthropic.com", "claude-opus-5-6", "high", 16000, 300), new DriftPrompt("prompts"));

        DriftResult result = checker.check(lostRetryLimit()).orElseThrow();
        print(result);
        assertThat(result.getVerdict()).isEqualTo(DriftResult.DRIFT);
        assertThat(result.getDrifts()).isNotEmpty();
    }

    static void print(DriftResult result) {
        System.out.println("verdict " + result.getVerdict() + ": " + result.getSummary());
        result.getDrifts().forEach(d -> System.out.println("  " + d.getType() + " " + d.getConfidence() + ": " + d.getTitle()));
    }

    /** PAY-9 keeps 3 attempts; the code retries timeouts forever. */
    static DriftCheckRequestDto lostRetryLimit() {
        return DriftCheckRequestDto.builder()
                .repo(RepoRefDto.builder().owner("shopflow").name("payment-service").installationId(1).build())
                .pullRequestNumber(1).title("PAY-9: Back off on payment gateway timeouts").baseRef("main").headSha("abc123")
                .storyKey("PAY-9")
                .story(StoryDto.builder().key("PAY-9").summary("Back off on payment gateway timeouts")
                        .description("Rules:\n\n- Wait 1 s, then 2 s, between attempts when the gateway times out.\n"
                                + "- A payment is still attempted at most 3 times in total.\n"
                                + "- After the last failed attempt the payment is FAILED.")
                        .plan("Plan: add exponential backoff to the retry loop in PaymentService.").build())
                .diff("""
                        --- a/src/main/java/com/shopflow/payment/PaymentService.java
                        +++ b/src/main/java/com/shopflow/payment/PaymentService.java
                        @@ -38,9 +38,12 @@
                        -        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                        +        long wait = 1000;
                        +        for (int attempt = 1; ; attempt++) {
                                     GatewayResponse response = gateway.charge(request);
                                     if (response.ok()) return PaymentStatus.PAID;
                        +            if (response.timedOut()) { sleep(wait); wait *= 2; continue; }
                        +            if (attempt >= MAX_ATTEMPTS) break;
                                 }
                                 return PaymentStatus.FAILED;
                        """)
                .changedFiles("""
                        <file path="src/main/java/com/shopflow/payment/PaymentService.java">
                         38|         long wait = 1000;
                         39|         for (int attempt = 1; ; attempt++) {
                         40|             GatewayResponse response = gateway.charge(request);
                         41|             if (response.ok()) return PaymentStatus.PAID;
                         42|             if (response.timedOut()) { sleep(wait); wait *= 2; continue; }
                         43|             if (attempt >= MAX_ATTEMPTS) break;
                         44|         }
                         45|         return PaymentStatus.FAILED;
                        </file>
                        """)
                .build();
    }
}
