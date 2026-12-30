package com.gatemarshal.baseline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.claude.ClaudeClient;
import com.gatemarshal.claude.ClaudeCodeDriftChecker;
import com.gatemarshal.claude.ClaudeException;
import com.gatemarshal.claude.ClaudeReplyDto;
import com.gatemarshal.claude.ClaudeRequestDto;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a service's business rules from its code on day one (T39): picks the source files
 * (Java, SQL, configuration; no tests), asks Claude with prompts/baseline.md, and keeps only the
 * rules whose quote is in the lines they cite, as the drift guardrail does for drifts.
 */
@Slf4j
@Component
public class BaselineReader {

    /** What goes to Claude at most: enough for a service, small enough for one answer. */
    static final int MAX_FILES = 80;
    static final int MAX_CHARS = 180_000;
    static final int MAX_FILE_CHARS = 30_000;
    static final int MAX_RANGE = 40;
    private static final Pattern SOURCE = Pattern.compile(".*\\.(java|kt|sql|ya?ml|properties)$");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GitHubClient github;
    private final ClaudeClient api;
    private final ClaudeCodeDriftChecker cli;
    private final BaselinePrompt prompt;
    private final String engine;
    private final String effort;

    public BaselineReader(GitHubClient github, ClaudeClient api, ClaudeCodeDriftChecker cli, BaselinePrompt prompt,
            @Value("${gatemarshal.baseline.engine:${gatemarshal.drift.engine:samples}}") String engine,
            @Value("${gatemarshal.baseline.effort:high}") String effort) {
        this.github = github;
        this.api = api;
        this.cli = cli;
        this.prompt = prompt;
        this.engine = engine == null ? "samples" : engine.strip().toLowerCase(Locale.ROOT);
        this.effort = effort;
    }

    /** null when Claude can read a baseline; else why not, said on the issue as is. */
    public String whyNotClaude() {
        return switch (engine) {
            case "claude" -> api.isConfigured() ? null : "the baseline uses the Claude API, but ANTHROPIC_API_KEY is not set";
            case "claude-code" -> null;
            default -> "Claude is off (GATEMARSHAL_DRIFT_ENGINE is samples), and only Claude can read a baseline from code";
        };
    }

    /**
     * Reads the service at {@code commit}. {@code otherServices} are the ledger's other services with
     * their summaries, so contracts can name them; {@code takenKeys} are rule keys already in the ledger.
     */
    public BaselineDto read(RepoRefDto repo, String commit, Map<String, String> otherServices, Set<String> takenKeys) {
        Map<String, Long> all = github.listFiles(repo, commit);
        List<String> picked = new ArrayList<>();
        List<String> notRead = new ArrayList<>();
        pick(all, picked, notRead);
        Map<String, String> files = new LinkedHashMap<>();
        long chars = 0;
        for (String path : picked) {
            String text = github.getFileContent(repo, path, commit).orElse("").replace("\r\n", "\n");
            if (text.length() > MAX_FILE_CHARS || chars + text.length() > MAX_CHARS) {
                notRead.add(path);
                continue;
            }
            files.put(path, text);
            chars += text.length();
        }
        String service = repo.getName();
        String prefix = keyPrefix(service);
        log.info("Baseline {}: {} files read ({} chars), {} not read", repo.getFullName(), files.size(), chars, notRead.size());
        String user = prompt.user(service, prefix, otherServices, files, notRead);
        JsonNode answer = JSON.readTree(ask("baseline " + repo.getFullName(), user));

        BaselineDto.BaselineDtoBuilder out = BaselineDto.builder().service(service).commit(commit)
                .repoUrl("https://github.com/" + repo.getFullName()).summary(text(answer, "summary"))
                .filesRead(files.size()).notRead(notRead);
        verify(answer.path("rules"), files, service, otherServices.keySet(), takenKeys, out);
        BaselineDto read = out.build();
        log.info("Baseline {}: {} rules kept, {} dropped {}", repo.getFullName(), read.getRules().size(), read.getDropped().size(),
                read.getDropped());
        return read;
    }

    private String ask(String label, String user) {
        if ("claude".equals(engine)) {
            ClaudeReplyDto reply = api.send(ClaudeRequestDto.builder().label(label).system(prompt.getSystem()).user(user)
                    .schema(prompt.getSchema()).effort(effort).build());
            if (!reply.isComplete() || reply.getText() == null) {
                throw new ClaudeException("the reply stopped with " + reply.getStopReason());
            }
            return reply.getText();
        }
        return cli.ask(label, prompt.getSystem(), prompt.getSchema(), user, effort);
    }

    /** The source files to read, main code before configuration, in path order; tests and build output left out. */
    static void pick(Map<String, Long> all, List<String> picked, List<String> notRead) {
        List<String> code = new ArrayList<>();
        List<String> config = new ArrayList<>();
        for (String path : all.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            boolean test = lower.contains("/test/") || lower.startsWith("test/") || lower.contains("/tests/")
                    || lower.matches(".*(test|tests|it)\\.(java|kt)$");
            boolean build = lower.startsWith("target/") || lower.startsWith("build/") || lower.contains("/node_modules/")
                    || lower.startsWith(".") || lower.contains("/.");
            if (test || build || !SOURCE.matcher(lower).matches()) {
                continue;
            }
            (lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".sql") ? code : config).add(path);
        }
        for (String path : concat(code, config)) {
            (picked.size() < MAX_FILES ? picked : notRead).add(path);
        }
    }

    /** Keeps the rules that hold up against the code; corrects a line range when the quote is elsewhere in the file. */
    static void verify(JsonNode rules, Map<String, String> files, String service, Set<String> otherServices,
            Set<String> takenKeys, BaselineDto.BaselineDtoBuilder out) {
        String prefix = keyPrefix(service);
        Set<String> used = new LinkedHashSet<>(takenKeys);
        for (JsonNode r : rules) {
            String key = cleanKey(text(r, "key"), prefix);
            String statement = text(r, "statement");
            String file = text(r, "file");
            String quote = normalize(text(r, "quote"));
            if (statement == null || statement.isBlank()) {
                out.dropped(key + ": no statement");
                continue;
            }
            String source = file == null ? null : files.get(file);
            if (source == null) {
                out.dropped(key + ": cites " + file + ", which was not read");
                continue;
            }
            if (quote.isEmpty()) {
                out.dropped(key + ": no quote from the code");
                continue;
            }
            String[] lines = source.split("\n", -1);
            int start = r.path("start_line").asInt();
            int end = Math.max(start, r.path("end_line").asInt());
            if (!within(lines, start, end, quote)) {
                int at = find(lines, quote);
                if (at < 0) {
                    out.dropped(key + ": the quote is not in " + file);
                    continue;
                }
                start = at;
                end = at;
            }
            if (end - start + 1 > MAX_RANGE) {
                int at = find(lines, quote, start, end);
                start = at < 0 ? start : at;
                end = Math.min(lines.length, at + 5);
            }
            String unique = key;
            for (int n = 2; used.contains(unique); n++) {
                unique = key + "_" + n;
            }
            used.add(unique);
            Set<String> binds = new LinkedHashSet<>();
            binds.add(service);
            for (JsonNode s : r.path("binds")) {
                if (otherServices.contains(s.asString())) {
                    binds.add(s.asString());
                }
            }
            out.rule(BaselineRuleDto.builder().key(unique).statement(statement.strip()).services(binds).file(file)
                    .startLine(start).endLine(end).quote(text(r, "quote").strip())
                    .snippet(String.join("\n", java.util.Arrays.copyOfRange(lines, start - 1, Math.min(end, lines.length)))).build());
        }
    }

    /** "payment-service" → "payment". */
    static String keyPrefix(String service) {
        String name = service.toLowerCase(Locale.ROOT).replaceAll("[-_]?service$", "");
        return name.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** A key in the ledger's form: lower case, "<prefix>." or "contract." in front. */
    static String cleanKey(String raw, String prefix) {
        String key = raw == null ? "rule" : raw.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.]+", "_")
                .replaceAll("\\.+", ".").replaceAll("^[._]+|[._]+$", "");
        if (key.startsWith("contract.") || key.startsWith(prefix + ".")) {
            return key;
        }
        String name = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
        return prefix + "." + (name.isEmpty() ? "rule" : name);
    }

    private static boolean within(String[] lines, int start, int end, String quote) {
        if (start < 1 || start > lines.length) {
            return false;
        }
        StringBuilder range = new StringBuilder();
        for (int i = start; i <= Math.min(end, lines.length); i++) {
            range.append(lines[i - 1]).append(' ');
        }
        return normalize(range.toString()).contains(quote);
    }

    private static int find(String[] lines, String quote) {
        return find(lines, quote, 1, lines.length);
    }

    /** The first line (1-based) in the range that holds the quote, or -1. */
    private static int find(String[] lines, String quote, int from, int to) {
        for (int i = from; i <= Math.min(to, lines.length); i++) {
            if (normalize(lines[i - 1]).contains(quote) || (!normalize(lines[i - 1]).isEmpty() && quote.startsWith(normalize(lines[i - 1]))
                    && within(lines, i, Math.min(lines.length, i + 4), quote))) {
                return i;
            }
        }
        return -1;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isString() ? v.asString() : null;
    }
}
