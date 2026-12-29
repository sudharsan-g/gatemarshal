package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ClaudeClientTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FakeClaudeApi api;
    private ClaudeClient claude;

    @BeforeEach
    void setUp() throws Exception {
        api = new FakeClaudeApi();
        claude = new ClaudeClient("sk-ant-api03-test", api.baseUrl(), "claude-opus-5-6", "high", 16000, 30);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    private static ClaudeRequestDto request() {
        return ClaudeRequestDto.builder()
                .label("test")
                .system("You are a checker.")
                .user("Check this.")
                .schema(JSON.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"ok\"],"
                        + "\"properties\":{\"ok\":{\"type\":\"boolean\"}}}"))
                .build();
    }

    @Test
    void sendsTheSettingsTheDriftCheckNeeds() {
        api.reply("end_turn", "{\"ok\":true}");

        claude.send(request());

        JsonNode body = api.requests.get(0);
        assertThat(body.path("model").asString()).isEqualTo("claude-opus-5-6");
        assertThat(body.path("max_tokens").asInt()).isEqualTo(16000);
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("system").get(0).path("text").asString()).isEqualTo("You are a checker.");
        assertThat(body.path("system").get(0).path("cache_control").path("type").asString()).isEqualTo("ephemeral");
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("user");
        assertThat(body.path("output_config").path("effort").asString()).isEqualTo("high");
        assertThat(body.path("output_config").path("format").path("type").asString()).isEqualTo("json_schema");
        assertThat(body.path("output_config").path("format").path("schema").path("required").get(0).asString()).isEqualTo("ok");
        assertThat(body.path("fallbacks").asString()).isEqualTo("default");
        assertThat(body.has("thinking")).isFalse();
        assertThat(api.headers.get(0).get("Anthropic-beta")).anySatisfy(v -> assertThat(v).contains("server-side-fallback-2026-07-01"));
        assertThat(api.headers.get(0).get("Authorization")).containsExactly("Bearer sk-ant-api03-test");
    }

    @Test
    void cachedPrefixIsItsOwnCachedBlockBeforeTheRest() {
        api.reply("end_turn", "{\"ok\":true}");

        claude.send(ClaudeRequestDto.builder().label("t").system("S").cachedUserPrefix("<ledger_rules>\n[]\n</ledger_rules>")
                .user("<story/>").schema(request().getSchema()).build());

        JsonNode content = api.requests.get(0).path("messages").get(0).path("content");
        assertThat(content).hasSize(2);
        assertThat(content.get(0).path("text").asString()).startsWith("<ledger_rules>");
        assertThat(content.get(0).path("cache_control").path("type").asString()).isEqualTo("ephemeral");
        assertThat(content.get(1).path("text").asString()).isEqualTo("<story/>");
        assertThat(content.get(1).has("cache_control")).isFalse();
    }

    @Test
    void readsTheTextStopReasonAndUsage() {
        api.reply("end_turn", "{\"ok\":true}");

        ClaudeReplyDto reply = claude.send(request());

        assertThat(reply.getText()).isEqualTo("{\"ok\":true}");
        assertThat(reply.isComplete()).isTrue();
        assertThat(reply.getModel()).isEqualTo("claude-opus-5-6");
        assertThat(reply.getInputTokens()).isEqualTo(1200);
        assertThat(reply.getCacheReadTokens()).isEqualTo(3000);
        assertThat(reply.getOutputTokens()).isEqualTo(850);
        assertThat(reply.getUsageLine()).contains("end_turn", "1,200 in", "3,000 cache read", "850 out");
    }

    @Test
    void cutOffReplyIsReturnedAsIncomplete() {
        api.reply("max_tokens", "{\"ok\":");

        ClaudeReplyDto reply = claude.send(request());

        assertThat(reply.isComplete()).isFalse();
        assertThat(reply.getStopReason()).isEqualTo("max_tokens");
    }

    @Test
    void apiErrorBecomesClaudeException() {
        api.error(400, "bad schema");

        assertThatThrownBy(() -> claude.send(request()))
                .isInstanceOf(ClaudeException.class)
                .hasMessageContaining("HTTP 400");
    }

    @Test
    void withoutAnApiKeyItIsNotConfigured() {
        ClaudeClient none = new ClaudeClient("", api.baseUrl(), "claude-opus-5-6", "high", 16000, 30);

        assertThat(none.isConfigured()).isFalse();
        assertThatThrownBy(() -> none.send(request())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void timeoutsAreToldApartFromOtherFailures() {
        assertThat(ClaudeClient.isTimeout(new RuntimeException("stream", new java.net.SocketTimeoutException("read timed out")))).isTrue();
        assertThat(ClaudeClient.isTimeout(new RuntimeException(new java.net.http.HttpTimeoutException("request timed out")))).isTrue();
        assertThat(ClaudeClient.isTimeout(new RuntimeException(new java.net.ConnectException("refused")))).isFalse();
    }
}
