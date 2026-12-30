package com.gatemarshal.baseline;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.claude.DriftPrompt;

import lombok.Getter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The baseline prompt (prompts/baseline.md) and its output schema (prompts/baseline_schema.json), read once (T39). */
@Component
public class BaselinePrompt {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Getter
    private final String system;
    private final String userTemplate;
    @Getter
    private final JsonNode schema;

    @Autowired
    public BaselinePrompt(@Value("${gatemarshal.claude.prompts-dir:prompts}") String promptsDir) {
        this(DriftPrompt.promptFile(promptsDir, "baseline.md"), DriftPrompt.promptFile(promptsDir, "baseline_schema.json"));
    }

    BaselinePrompt(String markdown, String schemaJson) {
        this.system = DriftPrompt.section(markdown, "## System", "## User message");
        this.userTemplate = DriftPrompt.section(markdown, "## User message", null);
        this.schema = JSON.readTree(schemaJson);
    }

    /** The user turn: the service, the other services in the ledger, and its files with numbered lines. */
    public String user(String service, String keyPrefix, Map<String, String> otherServices, Map<String, String> files,
            List<String> notRead) {
        String others = otherServices.isEmpty() ? "none"
                : otherServices.entrySet().stream().map(e -> "- " + e.getKey() + (e.getValue() == null ? "" : ": " + e.getValue()))
                        .collect(Collectors.joining("\n"));
        StringBuilder sources = new StringBuilder();
        files.forEach((path, text) -> {
            sources.append("<file path=\"").append(path).append("\">\n");
            String[] lines = text.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                sources.append(i + 1).append("| ").append(lines[i]).append('\n');
            }
            sources.append("</file>\n\n");
        });
        return userTemplate.replace("{{service}}", service).replace("{{key_prefix}}", keyPrefix)
                .replace("{{other_services}}", others).replace("{{not_read}}", notRead.isEmpty() ? "none" : String.join("\n", notRead))
                .replace("{{files}}", sources.toString().strip());
    }
}
