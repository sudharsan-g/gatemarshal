package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SampleDriftCheckerTests {

    // Tests run in backend/, so "prompts/samples" is found one level up, as when run from the IDE.
    private final SampleDriftChecker checker = new SampleDriftChecker("prompts/samples");

    private static DriftCheckRequestDto story(String key) {
        return DriftCheckRequestDto.builder().storyKey(key).headSha("abc").build();
    }

    @Test
    void loadsTheThreeSamplesByStoryKey() {
        assertThat(checker.getStoryKeys()).containsExactly("PAY-118", "PAY-171", "PAY-185");
    }

    @Test
    void returnsTheSampleForTheStory() {
        DriftResult result = checker.check(story("PAY-171")).orElseThrow();
        assertThat(result.getVerdict()).isEqualTo("drift");
        assertThat(result.getStoryTitle()).isEqualTo("Back off on payment gateway timeouts");

        DriftResult.Drift drift = result.getDrifts().get(0);
        assertThat(drift.getType()).isEqualTo("changed");
        assertThat(drift.getStoryQuote()).isEqualTo("A payment is still tried at most 3 times in total.");
        assertThat(drift.getCodeRef().getFile()).endsWith("PaymentService.java");
        assertThat(drift.getCodeRef().getLineStart()).isEqualTo(42);
        assertThat(drift.getCodeRef().getLineEnd()).isEqualTo(47);
        assertThat(drift.getConfidence()).isEqualTo("high");
    }

    @Test
    void unknownStoryHasNoResult() {
        assertThat(checker.check(story("REF-101"))).isEmpty();
    }

    @Test
    void missingFolderMeansNoResults() {
        assertThat(new SampleDriftChecker("no/such/folder").check(story("PAY-171"))).isEmpty();
    }
}
