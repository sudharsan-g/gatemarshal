package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;
import com.gatemarshal.github.dto.RepoRefDto;

class DriftReportTests {

    private final SampleDriftChecker samples = new SampleDriftChecker("prompts/samples");

    private DriftResult sample(String key) {
        return samples.check(DriftCheckRequestDto.builder().storyKey(key).build()).orElseThrow();
    }

    private static DriftReport.Context ctx(String key, String ambiguous) {
        return DriftReport.Context.builder()
                .repo(RepoRefDto.builder().owner("sudharsan-g").name("payment-service").installationId(1).build())
                .pullRequestNumber(4)
                .headSha("0ae7b939a7e70ed301c5257792d55c1c67de58c9")
                .storyKey(key)
                .checkerDescription("sample output")
                .ambiguousNote(ambiguous)
                .build();
    }

    @Test
    void driftFailsTheCheckWithEvidenceLink() {
        CheckRunRequestDto check = DriftReport.checkRun(sample("PAY-171"), ctx("PAY-171", null));
        assertThat(check.getStatus()).isEqualTo(CheckRunStatus.COMPLETED);
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(check.getTitle()).isEqualTo("1 drift from PAY-171");
        assertThat(check.getName()).isNull();
        assertThat(check.getHeadSha()).isNull();
        assertThat(check.getSummary())
                .contains("Changed (code does it differently):** Timeouts no longer count towards the 3-attempt limit")
                .contains("[PaymentService.java:42-47](https://github.com/sudharsan-g/payment-service/blob/"
                        + "0ae7b939a7e70ed301c5257792d55c1c67de58c9/src/main/java/com/shopflow/payment/PaymentService.java#L42-L47)")
                .contains("_Result from sample output._");
    }

    @Test
    void noDriftPasses() {
        CheckRunRequestDto check = DriftReport.checkRun(sample("PAY-118"), ctx("PAY-118", null));
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.SUCCESS);
        assertThat(check.getTitle()).isEqualTo("Matches PAY-118");
    }

    @Test
    void vagueStoryFailsAndAsksQuestions() {
        DriftResult result = sample("PAY-185");
        CheckRunRequestDto check = DriftReport.checkRun(result, ctx("PAY-185", null));
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(check.getTitle()).startsWith("PAY-185 needs clarification");
        assertThat(check.getSummary()).contains("The story is too vague to check fully");

        String comment = DriftReport.comment(result, ctx("PAY-185", null));
        assertThat(comment).contains("### Questions for the story owner");
        for (String q : result.getClarifyingQuestions()) {
            assertThat(comment).contains("- " + q);
        }
    }

    @Test
    void commentShowsStorySentenceNextToCode() {
        String comment = DriftReport.comment(sample("PAY-171"), ctx("PAY-171", null));
        assertThat(comment)
                .startsWith("## ❌ GateMarshal: 1 drift from PAY-171")
                .contains("**Story:** PAY-171 Back off on payment gateway timeouts · **Commit:** `0ae7b93`")
                .contains("#### 1. Timeouts no longer count towards the 3-attempt limit")
                .contains("_Changed (code does it differently) · high confidence_")
                .contains("**Story says:**\n> A payment is still tried at most 3 times in total.")
                .contains("**Code does:** [PaymentService.java:42-47](")
                .contains("```java\n} catch (GatewayTimeoutException e) {")
                .contains("<summary>What matches the story (1)</summary>")
                .contains("**Release note:**")
                .contains("This comment is updated on every push.");
    }

    @Test
    void ambiguousStoryKeyIsMentioned() {
        String note = "Several story keys found [PAY-171, PAY-118]; checked PAY-171.";
        assertThat(DriftReport.checkRun(sample("PAY-171"), ctx("PAY-171", note)).getSummary()).contains(note);
        assertThat(DriftReport.comment(sample("PAY-171"), ctx("PAY-171", note))).contains(note);
    }

    @Test
    void extraAndMissingDriftsSayWhatIsAbsent() {
        DriftResult result = DriftResult.parse("""
                {"verdict":"drift","summary":"s","story":{"key":"PAY-1","title":null},
                 "vague_story":{"is_vague":false,"reason":null,"questions":[]},"matches":[],
                 "drifts":[
                  {"type":"extra","title":"Adds a fee","story_quote":null,"explanation":"e","confidence":"medium",
                   "code_ref":{"file":"a/Fee.java","line_start":7,"line_end":7,"snippet":"fee();"}},
                  {"type":"missing","title":"No notice","story_quote":"Send a notice.","code_ref":null,
                   "explanation":"e","confidence":"low"}],
                 "release_note":null}
                """);
        String comment = DriftReport.comment(result, ctx("PAY-1", null));
        assertThat(comment)
                .contains("**Story says:** nothing about this.")
                .contains("**Code does:** [Fee.java:7](https://github.com/sudharsan-g/payment-service/blob/"
                        + "0ae7b939a7e70ed301c5257792d55c1c67de58c9/a/Fee.java#L7)")
                .contains("**Code does:** nothing, this is missing from the code.")
                .doesNotContain("Release note");
        assertThat(DriftReport.title(result, "PAY-1")).isEqualTo("2 drifts from PAY-1");
    }
}
