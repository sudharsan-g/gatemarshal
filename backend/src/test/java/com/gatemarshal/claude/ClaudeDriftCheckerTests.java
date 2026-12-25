package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;

class ClaudeDriftCheckerTests {

    private static final String DRIFT_SAMPLE = "../prompts/samples/drift.payment-gateway-backoff.json";

    private FakeClaudeApi api;
    private ClaudeDriftChecker checker;
    private String drift;

    @BeforeEach
    void setUp() throws Exception {
        api = new FakeClaudeApi();
        checker = new ClaudeDriftChecker(new ClaudeClient("sk-test", api.baseUrl(), "claude-opus-5-6", "high", 16000, 30),
                new DriftPrompt("prompts"));
        drift = Files.readString(Path.of(DRIFT_SAMPLE));
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    private static DriftCheckRequestDto request() {
        return DriftCheckRequestDto.builder()
                .repo(RepoRefDto.builder().owner("sudharsan-g").name("payment-service").installationId(1).build())
                .pullRequestNumber(6).title("PAY-9: Back off on gateway timeouts").headSha("abc123").baseRef("main")
                .storyKey("PAY-9")
                .story(StoryDto.builder().key("PAY-9").summary("Back off on payment gateway timeouts")
                        .description("Rules:\n\n- Keep the limit of 3 attempts.").plan("Plan: exponential backoff.").build())
                .diff("--- a/PaymentService.java\n+++ b/PaymentService.java")
                .build();
    }

    @Test
    void validAnswerBecomesTheResult() {
        api.reply("end_turn", drift);

        DriftResult result = checker.check(request()).orElseThrow();

        assertThat(result.getVerdict()).isEqualTo(DriftResult.DRIFT);
        assertThat(api.requests).hasSize(1);
        String user = api.requests.get(0).path("messages").get(0).path("content").toString();
        assertThat(user).contains("Keep the limit of 3 attempts.", "Plan: exponential backoff.", "PaymentService.java");
    }

    @Test
    void invalidJsonIsRetriedOnce() {
        api.reply("end_turn", "{\"verdict\": \"drift\"").reply("end_turn", drift);

        assertThat(checker.check(request())).isPresent();
        assertThat(api.requests).hasSize(2);
    }

    @Test
    void answerThatBreaksTheSchemaIsRetried() {
        api.reply("end_turn", drift.replace("\"verdict\": \"drift\"", "\"verdict\": \"looks_fine\"")).reply("end_turn", drift);

        assertThat(checker.check(request())).isPresent();
        assertThat(api.requests).hasSize(2);
    }

    @Test
    void secondBadAnswerGivesUp() {
        api.reply("refusal", "").reply("max_tokens", "{\"verdict\":");

        assertThatThrownBy(() -> checker.check(request()))
                .isInstanceOf(ClaudeException.class)
                .hasMessageContaining("after 2 attempts")
                .hasMessageContaining("max_tokens");
        assertThat(api.requests).hasSize(2);
    }
}
