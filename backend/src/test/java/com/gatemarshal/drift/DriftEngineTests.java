package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gatemarshal.claude.ClaudeClient;
import com.gatemarshal.claude.ClaudeCodeDriftChecker;
import com.gatemarshal.claude.ClaudeDriftChecker;
import com.gatemarshal.claude.DriftPrompt;

class DriftEngineTests {

    private static final DriftPrompt PROMPT = new DriftPrompt("prompts");
    private static final SampleDriftChecker SAMPLES = new SampleDriftChecker("prompts/samples");

    private static final ClaudeCodeDriftChecker CLAUDE_CODE = new ClaudeCodeDriftChecker("claude", "claude-opus-5-6", "high", 30, PROMPT);

    @Test
    void claudeCodeWhenAsked() {
        assertThat(new DriftEngine("claude-code", claude(""), CLAUDE_CODE, SAMPLES).getDescription())
                .isEqualTo("Claude via Claude Code (claude-opus-5-6)");
    }

    private static ClaudeDriftChecker claude(String apiKey) {
        return new ClaudeDriftChecker(new ClaudeClient(apiKey, "http://127.0.0.1:1", "claude-opus-5-6", "high", 16000, 30), PROMPT);
    }

    @Test
    void samplesByDefault() {
        assertThat(new DriftEngine("samples", claude("sk-test"), CLAUDE_CODE, SAMPLES).getDescription()).startsWith("sample output");
    }

    @Test
    void claudeWhenAskedAndAKeyIsSet() {
        assertThat(new DriftEngine("claude", claude("sk-test"), CLAUDE_CODE, SAMPLES).getDescription()).isEqualTo("Claude (claude-opus-5-6)");
    }

    @Test
    void claudeWithoutAKeyFallsBackToSamples() {
        assertThat(new DriftEngine("claude", claude(""), CLAUDE_CODE, SAMPLES).getDescription()).startsWith("sample output");
    }
}
