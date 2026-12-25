package com.gatemarshal.story;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;

class StoryIdExtractorTests {

    private final StoryIdExtractor demo = new StoryIdExtractor("PAY, chk ,REF");
    private final StoryIdExtractor anyKey = new StoryIdExtractor("");

    @ParameterizedTest(name = "title \"{0}\" -> {1}")
    @CsvSource(delimiter = '|', value = {
        "PAY-118: Limit payment retries to 3             | PAY-118",
        "[CHK-130] Validate customer phone numbers       | CHK-130",
        "REF-201a: approve small refunds instantly       | REF-201a",
        "Fix retry limit (PAY-171)                       | PAY-171",
        "PAY-118/PAY-140 follow-up                       | PAY-118",
    })
    void findsKeyInTitle(String title, String expected) {
        StoryReferenceDto story = demo.extract(title, "story/whatever", null);
        assertThat(story.getStoryKey()).isEqualTo(expected);
        assertThat(story.getSource()).isEqualTo(StorySource.TITLE);
    }

    @Test
    void titleWinsOverBranchAndDescription() {
        StoryReferenceDto story = demo.extract("PAY-185: Faster checkout", "story/pay-140-approval", "Follows PAY-118.");
        assertThat(story.getStoryKey()).isEqualTo("PAY-185");
        assertThat(story.getAllKeys()).containsExactly("PAY-185", "PAY-140", "PAY-118");
        assertThat(story.isAmbiguous()).isFalse();
    }

    @Test
    void lowerCaseBranchIsNormalised() {
        StoryReferenceDto story = demo.extract("Faster checkout", "story/pay-185-faster-checkout", "");
        assertThat(story.getStoryKey()).isEqualTo("PAY-185");
        assertThat(story.getSource()).isEqualTo(StorySource.BRANCH);
    }

    @Test
    void splitStoryLetterSurvivesInBranch() {
        assertThat(demo.extract("Instant refunds", "story/ref-201a-instant-small", null).getStoryKey()).isEqualTo("REF-201a");
    }

    @Test
    void descriptionIsTheLastResort() {
        StoryReferenceDto story = demo.extract("Faster checkout", "story/payment-faster-checkout", "Implements PAY-185 for returning customers.");
        assertThat(story.getStoryKey()).isEqualTo("PAY-185");
        assertThat(story.getSource()).isEqualTo(StorySource.DESCRIPTION);
    }

    @Test
    void ourCurrentDemoPrHasNoKey() {
        // payment-service PR #3 as it is today: title "Story/payment faster checkout".
        StoryReferenceDto story = demo.extract("Story/payment faster checkout", "story/payment-faster-checkout", null);
        assertThat(story.isFound()).isFalse();
        assertThat(story.getAllKeys()).isEmpty();
    }

    @Test
    void twoKeysInTheTitleAreFlaggedAsAmbiguous() {
        StoryReferenceDto story = demo.extract("PAY-118, PAY-140: retries and approval", null, null);
        assertThat(story.getStoryKey()).isEqualTo("PAY-118");
        assertThat(story.isAmbiguous()).isTrue();
    }

    @ParameterizedTest(name = "\"{0}\" is not a story key")
    @CsvSource(delimiter = '|', value = {
        "Use SHA-256 for webhook signatures",
        "Read files as UTF-8",
        "Follow ISO-8601 dates",
        "Bump to v2-3 of the client",
        "PAY-118xy is not a key",
        "XPAY-118 has another prefix",
    })
    void ignoresThingsThatOnlyLookLikeKeys(String title) {
        assertThat(demo.extract(title, null, null).isFound()).as(title).isFalse();
    }

    @Test
    void withoutConfiguredKeysAnyTrackerKeyCountsButKnownPrefixesDoNot() {
        assertThat(anyKey.extract("ABC-42: something", null, null).getStoryKey()).isEqualTo("ABC-42");
        assertThat(anyKey.extract("Use SHA-256 and UTF-8", null, null).isFound()).isFalse();
    }

    @Test
    void codeAndCommentsInDescriptionAreIgnored() {
        String description = "Hashes with `PAY-999`.\n```\nexample: PAY-777\n```\n<!-- template: PAY-000 -->\nNo story here.";
        assertThat(demo.extract("Refactor", "chore/refactor", description).isFound()).isFalse();
    }

    @Test
    void nullsAreSafe() {
        assertThat(demo.extract(null, null, null).isFound()).isFalse();
    }

    @Test
    void neutralCheckExplainsHowToLinkAStory() {
        CheckRunRequestDto check = NoStoryCheck.request("abc123", demo.getProjectKeys());
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(check.getName()).isEqualTo("GateMarshal");
        assertThat(check.getHeadSha()).isEqualTo("abc123");
        assertThat(check.getTitle()).isEqualTo("No story linked");
        assertThat(check.getSummary()).contains("`CHK-`, `PAY-`, `REF-`").contains("CHK-118: ").contains("story/chk-118-");
        assertThat(demo.getProjectKeys()).isEqualTo(Set.of("PAY", "CHK", "REF"));
    }
}
