package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Keeps prompts/drift_check.md usable by the backend: two sections, documented placeholders only. */
class DriftCheckPromptTests {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    private static String prompt() throws IOException {
        return Files.readString(Path.of("..", "prompts", "drift_check.md"));
    }

    private static String section(String text, String heading) {
        int start = text.indexOf("\n## " + heading + "\n");
        assertThat(start).as("section '## " + heading + "'").isNotNegative();
        int bodyStart = start + heading.length() + 5;
        int next = text.indexOf("\n## ", bodyStart);
        return next < 0 ? text.substring(bodyStart) : text.substring(bodyStart, next);
    }

    private static Set<String> placeholders(String text) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    @Test
    void systemSectionHasNoPlaceholdersSoItCanBeCached() throws IOException {
        assertThat(placeholders(section(prompt(), "System"))).isEmpty();
    }

    @Test
    void userMessageUsesExactlyTheDocumentedPlaceholders() throws IOException {
        String text = prompt();
        Set<String> documented = placeholders(section(text, "Placeholders"));
        Set<String> used = placeholders(section(text, "User message"));
        assertThat(used).isNotEmpty().containsExactlyInAnyOrderElementsOf(documented);
    }
}
