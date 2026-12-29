package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.StorySummaryDto;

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
    void theEpicAndItsSiblingsFollowTheStory() {
        StoryDto story = StoryDto.builder().key("REF-9").summary("Pay out instantly approved refunds at once")
                .epicKey("REF-7").epicSummary("Instant refunds for small amounts")
                .epicDescription("Rules:\n- A refund under 2,000 is approved automatically, with no manager approval.")
                .sibling(StorySummaryDto.builder().key("REF-12").summary("Later work").status("To Do").statusCategory("new")
                        .service("refund-service").description("Not started.").build())
                .sibling(StorySummaryDto.builder().key("REF-8").summary("Approve refunds under 2,000 instantly").status("Done")
                        .statusCategory("done").service("refund-service")
                        .description("- A refund under 2,000 is approved at once with APPROVED_INSTANT.").build())
                .build();

        String user = prompt.user(DriftCheckRequestDto.builder().storyKey("REF-9").story(story).build());

        assertThat(user).doesNotContain("{{");
        assertThat(user).contains("""
                <epic key="REF-7">
                <title>Instant refunds for small amounts</title>
                <description>
                Rules:
                - A refund under 2,000 is approved automatically, with no manager approval.
                </description>
                <sibling key="REF-8" status="Done" shipped="yes" service="refund-service">
                <title>Approve refunds under 2,000 instantly</title>
                <description>
                - A refund under 2,000 is approved at once with APPROVED_INSTANT.
                </description>
                </sibling>
                <sibling key="REF-12" status="To Do" shipped="no" service="refund-service">""");
        assertThat(user.indexOf("</story>")).isLessThan(user.indexOf("<epic key")).isLessThan(user.indexOf("<pull_request"));
    }

    @Test
    void aStoryWithoutAnEpicGetsAnEmptyEpic() {
        assertThat(DriftPrompt.epic(StoryDto.builder().key("PAY-13").build())).isEqualTo("<epic/>");
        assertThat(DriftPrompt.epic(null)).isEqualTo("<epic/>");
    }

    @Test
    void manySiblingsAreCappedAndLongDescriptionsCut() {
        StoryDto.StoryDtoBuilder story = StoryDto.builder().key("CHK-20").epicKey("CHK-8");
        for (int i = 0; i < DriftPrompt.MAX_SIBLINGS + 3; i++) {
            story.sibling(StorySummaryDto.builder().key("CHK-" + (30 + i)).statusCategory("done").description("x".repeat(2000)).build());
        }

        String epic = DriftPrompt.epic(story.build());

        assertThat(epic.split("<sibling ", -1)).hasSize(DriftPrompt.MAX_SIBLINGS + 1);
        assertThat(epic).contains("<!-- 3 more stories in this epic left out -->", "x".repeat(DriftPrompt.MAX_SIBLING_CHARS) + " ...")
                .doesNotContain("x".repeat(DriftPrompt.MAX_SIBLING_CHARS + 1));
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
