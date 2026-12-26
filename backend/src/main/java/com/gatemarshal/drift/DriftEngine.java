package com.gatemarshal.drift;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.gatemarshal.claude.ClaudeCodeDriftChecker;
import com.gatemarshal.claude.ClaudeDriftChecker;

import lombok.extern.slf4j.Slf4j;

/**
 * Picks who answers the drift check: Claude, or the sample outputs. {@code gatemarshal.drift.engine}
 * is "samples" (default), "claude" (the API; without
 * an API key it falls back to the samples) or "claude-code" (the Claude Code CLI and its sign-in).
 */
@Slf4j
@Primary
@Component
public class DriftEngine implements DriftChecker {

    private final DriftChecker active;

    public DriftEngine(@Value("${gatemarshal.drift.engine:samples}") String engine, ClaudeDriftChecker claude,
            ClaudeCodeDriftChecker claudeCode, SampleDriftChecker samples) {
        if ("claude-code".equalsIgnoreCase(engine.strip())) {
            active = claudeCode;
        } else if ("claude".equalsIgnoreCase(engine.strip())) {
            if (claude.isConfigured()) {
                active = claude;
            } else {
                log.warn("GATEMARSHAL_DRIFT_ENGINE=claude but ANTHROPIC_API_KEY is not set: using the sample outputs");
                active = samples;
            }
        } else {
            active = samples;
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logEngine() {
        log.info("Drift checks are answered by {}", active.getDescription());
    }

    @Override
    public Optional<DriftResult> check(DriftCheckRequestDto request) {
        return active.check(request);
    }

    @Override
    public boolean needsContext() {
        return active.needsContext();
    }

    @Override
    public String getDescription() {
        return active.getDescription();
    }
}
