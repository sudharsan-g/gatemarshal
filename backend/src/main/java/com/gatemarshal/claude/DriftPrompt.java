package com.gatemarshal.claude;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.tracker.StoryDto;

import lombok.Getter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The drift-check prompt (prompts/drift_check.md) and output schema (prompts/schema.json), read
 * once. The "## System" section is sent as is; "## User message" is filled in per PR.
 */
@Component
public class DriftPrompt {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LEDGER_END = "</ledger_rules>";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z_]+)}}");

    @Getter
    private final String system;
    private final String userTemplate;
    @Getter
    private final JsonNode schema;
    @Getter
    private final DriftResultValidator validator;

    @Autowired
    public DriftPrompt(@Value("${gatemarshal.claude.prompts-dir:prompts}") String promptsDir) {
        this(read(resolve(promptsDir).resolve("drift_check.md")), read(resolve(promptsDir).resolve("schema.json")));
    }

    /** From the file contents; Windows line endings (a Git checkout with autocrlf) are turned into \n. */
    DriftPrompt(String markdown, String schemaJson) {
        markdown = markdown.replace("\r\n", "\n").replace('\r', '\n');
        this.system = section(markdown, "## System", "## User message");
        this.userTemplate = section(markdown, "## User message", null);
        this.schema = JSON.readTree(schemaJson);
        this.validator = new DriftResultValidator(schemaJson);
    }

    /** The whole user turn for one PR. */
    public String user(DriftCheckRequestDto request) {
        List<String> parts = userParts(request);
        return parts.get(0) + "\n\n" + parts.get(1);
    }

    /**
     * The user turn in two parts: the {@code <ledger_rules>} block, which changes only when a PR
     * merges and is cached on its own, and everything after it.
     */
    public List<String> userParts(DriftCheckRequestDto request) {
        String filled = fillUser(request);
        int end = filled.indexOf(LEDGER_END);
        if (!filled.startsWith("<ledger_rules>") || end < 0) {
            throw new IllegalStateException("drift_check.md: the user message must start with the <ledger_rules> block");
        }
        end += LEDGER_END.length();
        return List.of(filled.substring(0, end), filled.substring(end).strip());
    }

    private String fillUser(DriftCheckRequestDto request) {
        StoryDto story = request.getStory();
        Map<String, String> values = new HashMap<>();
        values.put("story_key", request.getStoryKey());
        values.put("story_title", story == null ? null : story.getSummary());
        values.put("story_description", story == null ? null : story.getDescription());
        values.put("story_comments", story == null ? null : story.getPlan());
        values.put("ledger_rules", request.getLedgerRules() == null ? "[]" : request.getLedgerRules());
        values.put("repo", request.getRepo() == null ? null : request.getRepo().getFullName());
        values.put("pr_number", String.valueOf(request.getPullRequestNumber()));
        values.put("pr_title", request.getTitle());
        values.put("pr_body", request.getBody());
        values.put("base_ref", request.getBaseRef());
        values.put("head_sha", request.getHeadSha());
        values.put("diff", request.getDiff());
        values.put("changed_files", request.getChangedFiles());
        return fill(userTemplate, values);
    }

    /** Replaces each {{name}} in one pass, so text inside a value is never treated as a placeholder. */
    static String fill(String template, Map<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            if (!values.containsKey(m.group(1))) {
                throw new IllegalStateException("No value for placeholder {{" + m.group(1) + "}}");
            }
            String value = values.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String section(String markdown, String heading, String nextHeading) {
        int start = markdown.indexOf("\n" + heading + "\n");
        if (start < 0) {
            throw new IllegalStateException("drift_check.md has no '" + heading + "' section");
        }
        start += heading.length() + 2;
        int end = nextHeading == null ? markdown.length() : markdown.indexOf("\n" + nextHeading + "\n", start);
        return markdown.substring(start, end < 0 ? markdown.length() : end).strip();
    }

    private static Path resolve(String dir) {
        Path path = Path.of(dir);
        if (!Files.isDirectory(path) && !path.isAbsolute() && Files.isDirectory(Path.of("..").resolve(path))) {
            path = Path.of("..").resolve(path);
        }
        return path;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read prompt file " + file.toAbsolutePath().normalize(), e);
        }
    }
}
