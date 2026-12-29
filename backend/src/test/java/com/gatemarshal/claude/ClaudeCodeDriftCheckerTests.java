package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.github.dto.RepoRefDto;

/** Runs a stand-in "claude" shell script that records its arguments and input and prints queued answers. */
@DisabledOnOs(OS.WINDOWS)
class ClaudeCodeDriftCheckerTests {

    @TempDir
    Path tmp;

    private Path script;
    private String drift;

    @BeforeEach
    void setUp() throws Exception {
        drift = Files.readString(Path.of("../prompts/samples/drift.payment-gateway-backoff.json"));
        script = tmp.resolve("claude");
        Files.writeString(script, """
                #!/bin/sh
                dir="$(dirname "$0")"
                n=$(cat "$dir/count" 2>/dev/null || echo 0); n=$((n+1)); echo $n > "$dir/count"
                printf '%s\n' "$@" > "$dir/args.$n"
                pwd > "$dir/cwd.$n"
                env > "$dir/env.$n"
                cat > "$dir/stdin.$n"
                cat "$dir/reply.$n"
                """);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void reply(int n, String json) throws Exception {
        Files.writeString(tmp.resolve("reply." + n), json);
    }

    private static String success(String structured) {
        return "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"\","
                + "\"structured_output\":" + structured + ",\"total_cost_usd\":0.12,"
                + "\"usage\":{\"input_tokens\":900,\"output_tokens\":700,\"cache_read_input_tokens\":0,\"cache_creation_input_tokens\":5000}}";
    }

    private ClaudeCodeDriftChecker checker() {
        return new ClaudeCodeDriftChecker(script.toString(), "claude-opus-5-6", "high", 30, new DriftPrompt("prompts"));
    }

    private static DriftCheckRequestDto request() {
        return DriftCheckRequestDto.builder()
                .repo(RepoRefDto.builder().owner("sudharsan-g").name("payment-service").installationId(1).build())
                .pullRequestNumber(6).title("PAY-9: Back off on gateway timeouts").storyKey("PAY-9").headSha("abc").baseRef("main")
                .build();
    }

    @Test
    void runsPrintModeWithThePromptSchemaAndNoTools() throws Exception {
        reply(1, success(drift));

        DriftResult result = checker().check(request()).orElseThrow();

        assertThat(result.getVerdict()).isEqualTo(DriftResult.DRIFT);
        List<String> args = Files.readAllLines(tmp.resolve("args.1"));
        assertThat(args).containsSubsequence("-p", "--output-format", "json");
        assertThat(args).containsSubsequence("--model", "claude-opus-5-6", "--effort", "high", "--tools", "");
        assertThat(args).contains("--strict-mcp-config", "--no-session-persistence", "--system-prompt-file");
        assertThat(args.get(args.indexOf("--json-schema") + 1)).startsWith("{").contains("\"verdict\"");
        assertThat(Files.readString(tmp.resolve("stdin.1"))).contains("<story key=\"PAY-9\">", "PAY-9: Back off on gateway timeouts");
        assertThat(Files.readString(tmp.resolve("cwd.1"))).contains("gatemarshal-claude-");
        assertThat(Files.readString(tmp.resolve("env.1"))).doesNotContain("CLAUDECODE=", "ANTHROPIC_API_KEY=");
    }

    @Test
    void answerInTheResultTextIsUsedWhenThereIsNoStructuredOutput() throws Exception {
        reply(1, "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":"
                + com.fasterxml.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(drift) + "}");

        assertThat(checker().check(request())).isPresent();
    }

    @Test
    void badAnswerIsRetriedOnce() throws Exception {
        reply(1, success("{\"verdict\":\"looks_fine\"}"));
        reply(2, success(drift));

        assertThat(checker().check(request())).isPresent();
        assertThat(Files.readString(tmp.resolve("count")).strip()).isEqualTo("2");
    }

    @Test
    void errorsTwiceGivesUp() throws Exception {
        reply(1, "{\"type\":\"result\",\"subtype\":\"error_max_turns\",\"is_error\":true,\"result\":\"\"}");
        reply(2, "Not logged in. Please run /login");

        assertThatThrownBy(() -> checker().check(request()))
                .isInstanceOf(ClaudeException.class)
                .hasMessageContaining("after 2 attempts")
                .hasMessageContaining("Not logged in");
    }

    @Test
    void expiredSignInStopsWithoutRetrying() throws Exception {
        reply(1, "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":true,"
                + "\"result\":\"Failed to authenticate: OAuth token revoked. Please log in again.\"}");
        reply(2, success(drift));

        assertThatThrownBy(() -> checker().check(request()))
                .isInstanceOf(ClaudeSignInException.class)
                .hasMessageContaining("not signed in")
                .hasMessageContaining("/login");
        assertThat(Files.readString(tmp.resolve("count")).strip()).isEqualTo("1");
    }

    @Test
    void aTimeoutIsNotRetried() throws Exception {
        Files.writeString(script, """
                #!/bin/sh
                dir="$(dirname "$0")"
                n=$(cat "$dir/count" 2>/dev/null || echo 0); n=$((n+1)); echo $n > "$dir/count"
                exec sleep 30
                """);
        ClaudeCodeDriftChecker slow = new ClaudeCodeDriftChecker(script.toString(), "claude-opus-5-6", "high", 1,
                new DriftPrompt("prompts"));

        assertThatThrownBy(() -> slow.check(request()))
                .isInstanceOfSatisfying(ClaudeTimeoutException.class, e -> assertThat(e.getTimeoutSeconds()).isEqualTo(1))
                .hasMessageContaining("did not answer within 1 s");
        assertThat(Files.readString(tmp.resolve("count")).strip()).isEqualTo("1");
    }

    @Test
    void missingCommandIsAClaudeException() {
        ClaudeCodeDriftChecker missing = new ClaudeCodeDriftChecker(tmp.resolve("no-such-claude").toString(), "claude-opus-5-6",
                "high", 30, new DriftPrompt("prompts"));

        assertThatThrownBy(() -> missing.check(request())).isInstanceOf(ClaudeException.class).hasMessageContaining("Cannot run Claude Code");
    }

    @Test
    void windowsQuotingKeepsQuotesAndBackslashes() {
        assertThat(ClaudeCodeDriftChecker.windowsQuote("{\"a\":\"x y\"}")).isEqualTo("\"{\\\"a\\\":\\\"x y\\\"}\"");
        assertThat(ClaudeCodeDriftChecker.windowsQuote("say \\\"hi\\\"")).isEqualTo("\"say \\\\\\\"hi\\\\\\\"\"");
        assertThat(ClaudeCodeDriftChecker.windowsQuote("ends\\")).isEqualTo("\"ends\\\\\"");
    }
}
