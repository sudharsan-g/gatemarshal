package com.gatemarshal.claude;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftChecker;
import com.gatemarshal.drift.DriftResult;

import lombok.extern.slf4j.Slf4j;

/**
 * Asks Claude whether the PR does what its story says (T16). The answer must be complete
 * (stop reason end_turn) and match prompts/schema.json; otherwise it asks once more, then gives up
 * with a {@link ClaudeException} so the check is posted as neutral.
 */
@Slf4j
@Component
public class ClaudeDriftChecker implements DriftChecker {

    static final int ATTEMPTS = 2;

    private final ClaudeClient claude;
    private final DriftPrompt prompt;

    public ClaudeDriftChecker(ClaudeClient claude, DriftPrompt prompt) {
        this.claude = claude;
        this.prompt = prompt;
    }

    public boolean isConfigured() {
        return claude.isConfigured();
    }

    @Override
    public boolean needsContext() {
        return true;
    }

    @Override
    public String getDescription() {
        return "Claude (" + claude.getModel() + ")";
    }

    @Override
    public Optional<DriftResult> check(DriftCheckRequestDto request) {
        ClaudeRequestDto call = ClaudeRequestDto.builder()
                .label("drift check " + (request.getRepo() == null ? "" : request.getRepo().getFullName())
                        + "#" + request.getPullRequestNumber() + " " + request.getStoryKey())
                .system(prompt.getSystem())
                .cachedUserPrefix(prompt.userParts(request).get(0))
                .user(prompt.userParts(request).get(1))
                .schema(prompt.getSchema())
                .build();

        String lastProblem = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            ClaudeReplyDto reply = claude.send(call);
            lastProblem = problem(reply);
            if (lastProblem == null) {
                return Optional.of(DriftResult.parse(reply.getText()));
            }
            log.warn("Claude {} attempt {}/{} unusable: {}", call.getLabel(), attempt, ATTEMPTS, lastProblem);
        }
        throw new ClaudeException("Claude gave no usable answer after " + ATTEMPTS + " attempts: " + lastProblem);
    }

    /** Why the reply cannot be used, or null when it can. */
    private String problem(ClaudeReplyDto reply) {
        if (!reply.isComplete()) {
            return "stop reason " + reply.getStopReason();
        }
        if (reply.getText() == null || reply.getText().isBlank()) {
            return "no text in the reply";
        }
        List<String> problems = prompt.getValidator().problems(reply.getText());
        if (!problems.isEmpty()) {
            return "does not match schema.json: " + String.join("; ", problems.subList(0, Math.min(3, problems.size())));
        }
        return null;
    }
}
