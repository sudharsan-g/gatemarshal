package com.gatemarshal.claude;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftChecker;
import com.gatemarshal.drift.DriftResult;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks Claude through the Claude Code CLI in print mode ({@code claude -p}) instead of the API, so
 * the drift check runs on the Claude Code sign-in of the machine GateMarshal runs on. Same prompt,
 * schema, checks and one retry as {@link ClaudeDriftChecker}. No tools, no MCP servers, no
 * project settings: it runs in an empty temporary folder and only answers.
 */
@Slf4j
@Component
public class ClaudeCodeDriftChecker implements DriftChecker {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String command;
    private final String model;
    private final String effort;
    private final long timeoutSeconds;
    private final DriftPrompt prompt;

    public ClaudeCodeDriftChecker(@Value("${gatemarshal.claude-code.command:claude}") String command,
            @Value("${gatemarshal.claude.model:claude-opus-5-6}") String model,
            @Value("${gatemarshal.claude.effort:high}") String effort,
            @Value("${gatemarshal.claude.timeout-seconds:300}") long timeoutSeconds, DriftPrompt prompt) {
        this.command = command;
        this.model = model;
        this.effort = effort;
        this.timeoutSeconds = timeoutSeconds;
        this.prompt = prompt;
    }

    @Override
    public boolean needsContext() {
        return true;
    }

    @Override
    public String getDescription() {
        return "Claude via Claude Code (" + model + ")";
    }

    @Override
    public Optional<DriftResult> check(DriftCheckRequestDto request) {
        String label = "drift check " + (request.getRepo() == null ? "" : request.getRepo().getFullName()) + "#"
                + request.getPullRequestNumber() + " " + request.getStoryKey();
        String user = prompt.user(request);
        String lastProblem = null;
        for (int attempt = 1; attempt <= ClaudeDriftChecker.ATTEMPTS; attempt++) {
            String answer;
            try {
                answer = run(label, user);
            } catch (ClaudeSignInException | ClaudeTimeoutException e) {
                throw e;
            } catch (ClaudeException e) {
                lastProblem = e.getMessage();
                log.warn("Claude Code {} attempt {}/{} failed: {}", label, attempt, ClaudeDriftChecker.ATTEMPTS, lastProblem);
                continue;
            }
            List<String> problems = prompt.getValidator().problems(answer);
            if (problems.isEmpty()) {
                return Optional.of(DriftResult.parse(answer));
            }
            lastProblem = "does not match schema.json: " + String.join("; ", problems.subList(0, Math.min(3, problems.size())));
            log.warn("Claude Code {} attempt {}/{} unusable: {}", label, attempt, ClaudeDriftChecker.ATTEMPTS, lastProblem);
        }
        throw new ClaudeException("Claude Code gave no usable answer after " + ClaudeDriftChecker.ATTEMPTS + " attempts: " + lastProblem);
    }

    /** Runs claude -p once with the drift check prompt and returns the answer JSON. */
    String run(String label, String user) {
        return ask(label, prompt.getSystem(), prompt.getSchema(), user, effort);
    }

    /**
     * Runs claude -p once with the given system prompt and schema, no tools, and returns the answer
     * JSON (structured output, else the result text). Also used by the dashboard's Ask.
     */
    public String ask(String label, String system, JsonNode schema, String user, String askEffort) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("gatemarshal-claude-");
            Path systemFile = dir.resolve("system.md");
            Files.writeString(systemFile, system, StandardCharsets.UTF_8);

            List<String> args = new ArrayList<>(List.of(command, "-p",
                    "--output-format", "json",
                    "--json-schema", argument(JSON.writeValueAsString(schema)),
                    "--system-prompt-file", systemFile.toString(),
                    "--model", model,
                    "--effort", askEffort == null ? effort : askEffort,
                    "--tools", "",
                    "--strict-mcp-config",
                    "--no-session-persistence"));
            ProcessBuilder builder = new ProcessBuilder(args).directory(dir.toFile());
            builder.environment().remove("CLAUDECODE");
            builder.environment().remove("ANTHROPIC_API_KEY");

            long start = System.nanoTime();
            Process process = builder.start();
            CompletableFuture<String> stdout = CompletableFuture.supplyAsync(() -> readAll(process.getInputStream()));
            CompletableFuture<String> stderr = CompletableFuture.supplyAsync(() -> readAll(process.getErrorStream()));
            try (OutputStream in = process.getOutputStream()) {
                in.write(user.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new ClaudeTimeoutException("Claude Code did not answer within " + timeoutSeconds + " s", timeoutSeconds);
            }
            String out = stdout.join();
            long elapsed = (System.nanoTime() - start) / 1_000_000;
            if (process.exitValue() != 0 && out.isBlank()) {
                if (isSignInProblem(stderr.join())) {
                    throw new ClaudeSignInException("Claude Code is not signed in on this machine (" + abbreviate(stderr.join())
                            + "). Run 'claude', type /login, then restart GateMarshal or re-run the check.");
                }
                throw new ClaudeException("Claude Code exited with " + process.exitValue() + ": " + abbreviate(stderr.join()));
            }
            return answer(label, out, elapsed);
        } catch (IOException e) {
            throw new ClaudeException("Cannot run Claude Code ('" + command + "'): " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ClaudeException("Interrupted while waiting for Claude Code", e);
        } finally {
            deleteQuietly(dir);
        }
    }

    private static String answer(String label, String out, long elapsed) {
        JsonNode result;
        try {
            result = JSON.readTree(out);
        } catch (RuntimeException e) {
            throw new ClaudeException("Claude Code printed no JSON: " + abbreviate(out));
        }
        JsonNode usage = result.path("usage");
        log.info("Claude Code {}: {}, {} in ({} cache read, {} cache write), {} out, {} s, cost {} USD", label,
                result.path("subtype").asString("?"), usage.path("input_tokens").asLong(),
                usage.path("cache_read_input_tokens").asLong(), usage.path("cache_creation_input_tokens").asLong(),
                usage.path("output_tokens").asLong(), String.format("%.1f", elapsed / 1000.0),
                result.path("total_cost_usd").asString("?"));
        if (result.path("is_error").asBoolean(false) || !"success".equals(result.path("subtype").asString(""))) {
            String message = result.path("result").asString("");
            if (isSignInProblem(message)) {
                throw new ClaudeSignInException("Claude Code is not signed in on this machine (" + abbreviate(message)
                        + "). Run 'claude', type /login, then restart GateMarshal or re-run the check.");
            }
            throw new ClaudeException("Claude Code reported an error (" + result.path("subtype").asString("unknown") + "): "
                    + abbreviate(message));
        }
        JsonNode structured = result.path("structured_output");
        if (structured.isObject()) {
            return JSON.writeValueAsString(structured);
        }
        String text = result.path("result").asString("");
        if (text.isBlank()) {
            throw new ClaudeException("Claude Code returned no answer");
        }
        return text.strip();
    }

    /** On Windows, Java passes embedded quotes through unescaped, so quote the way Windows programs parse arguments. */
    private static String argument(String value) {
        return System.getProperty("os.name", "").startsWith("Windows") ? windowsQuote(value) : value;
    }

    /** Wraps in quotes; backslashes before a quote are doubled and the quote escaped (MSVC argument rules). */
    static String windowsQuote(String value) {
        StringBuilder out = new StringBuilder("\"");
        int backslashes = 0;
        for (char c : value.toCharArray()) {
            if (c == '\\') {
                backslashes++;
                continue;
            }
            if (c == '"') {
                out.append("\\".repeat(backslashes * 2 + 1)).append('"');
            } else {
                out.append("\\".repeat(backslashes)).append(c);
            }
            backslashes = 0;
        }
        out.append("\\".repeat(backslashes * 2)).append('"');
        return out.toString();
    }

    static boolean isSignInProblem(String message) {
        String m = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
        return m.contains("failed to authenticate") || m.contains("not logged in") || m.contains("please run /login")
                || m.contains("oauth token") || m.contains("oauth session") || m.contains("invalid api key");
    }

    private static String readAll(java.io.InputStream stream) {
        try {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String abbreviate(String text) {
        String oneLine = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        return oneLine.length() > 300 ? oneLine.substring(0, 300) + "..." : oneLine;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            log.debug("Could not delete {}", dir);
        }
    }
}
