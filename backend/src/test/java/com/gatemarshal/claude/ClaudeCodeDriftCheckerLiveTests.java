package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.gatemarshal.drift.DriftResult;

/**
 * One real drift check through the Claude Code CLI and its sign-in. Runs only when
 * GATEMARSHAL_CLAUDE_CODE_LIVE=1; set GATEMARSHAL_CLAUDE_CODE_COMMAND if claude is not on the PATH.
 */
@EnabledIfEnvironmentVariable(named = "GATEMARSHAL_CLAUDE_CODE_LIVE", matches = "1")
class ClaudeCodeDriftCheckerLiveTests {

    @Test
    void findsTheLostRetryLimit() {
        String command = System.getenv().getOrDefault("GATEMARSHAL_CLAUDE_CODE_COMMAND", "claude");
        ClaudeCodeDriftChecker checker = new ClaudeCodeDriftChecker(command, "claude-opus-5-6", "high", 300, new DriftPrompt("prompts"));

        DriftResult result = checker.check(ClaudeDriftCheckerLiveTests.lostRetryLimit()).orElseThrow();

        ClaudeDriftCheckerLiveTests.print(result);
        assertThat(result.getVerdict()).isEqualTo(DriftResult.DRIFT);
        assertThat(result.getDrifts()).isNotEmpty();
    }
}
