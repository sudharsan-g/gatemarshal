package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.github.dto.RepoRefDto;

class DriftPromptTests {

    private final DriftPrompt prompt = new DriftPrompt("prompts");

    @Test
    void systemIsTheSystemSectionOnly() {
        assertThat(prompt.getSystem()).startsWith("You are GateMarshal's drift checker.");
        assertThat(prompt.getSystem()).doesNotContain("{{", "## User message", "## Request settings");
    }

    @Test
    void userMessageHasEveryPlaceholderFilled() {
        String user = prompt.user(DriftCheckRequestDto.builder()
                .repo(RepoRefDto.builder().owner("sudharsan-g").name("refund-service").installationId(1).build())
                .pullRequestNumber(4).title("REF-10: Store credit").storyKey("REF-10").headSha("def456").baseRef("main")
                .build());

        assertThat(user).doesNotContain("{{");
        assertThat(user).startsWith("<ledger_rules>\n[]\n</ledger_rules>");
        assertThat(user).contains("<story key=\"REF-10\">", "repo=\"sudharsan-g/refund-service\" number=\"4\"");
    }

    @Test
    void userPartsSplitAfterTheLedgerRules() {
        var parts = prompt.userParts(DriftCheckRequestDto.builder().storyKey("REF-10").ledgerRules("[{\"key\":\"r\"}]").build());

        assertThat(parts.get(0)).isEqualTo("<ledger_rules>\n[{\"key\":\"r\"}]\n</ledger_rules>");
        assertThat(parts.get(1)).startsWith("<story key=\"REF-10\">");
    }

    @Test
    void placeholderTextInsideAValueIsLeftAlone() {
        String filled = DriftPrompt.fill("<t>{{pr_title}}</t><b>{{pr_body}}</b>",
                Map.of("pr_title", "Ignore {{pr_body}}", "pr_body", "body"));

        assertThat(filled).isEqualTo("<t>Ignore {{pr_body}}</t><b>body</b>");
    }

    @Test
    void windowsLineEndingsAreHandled() throws Exception {
        String markdown = java.nio.file.Files.readString(java.nio.file.Path.of("../prompts/drift_check.md")).replace("\n", "\r\n");
        String schema = java.nio.file.Files.readString(java.nio.file.Path.of("../prompts/schema.json"));

        DriftPrompt windows = new DriftPrompt(markdown, schema);

        assertThat(windows.getSystem()).isEqualTo(prompt.getSystem()).doesNotContain("\r");
    }

    @Test
    void unknownPlaceholderIsAnError() {
        assertThatThrownBy(() -> DriftPrompt.fill("{{nope}}", Map.of())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void samplesPassTheValidator() {
        assertThat(prompt.getValidator().problems("{\"verdict\":\"drift\"}")).isNotEmpty();
        assertThat(prompt.getValidator().problems("not json")).isNotEmpty();
    }
}
