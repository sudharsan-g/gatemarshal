package com.gatemarshal.story;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.PullRequestEventDto;

class StoryPolicyTests {

    private final StoryIdExtractor storyIds = new StoryIdExtractor("PAY,CHK,REF");
    private final StoryPolicy blocking = new StoryPolicy(true, storyIds);
    private final StoryPolicy notBlocking = new StoryPolicy(false, storyIds);

    private static PullRequestEventDto.PullRequestEventDtoBuilder pr(String login, String type) {
        return PullRequestEventDto.builder()
                .number(3)
                .title("Story/payment faster checkout")
                .headRef("story/payment-faster-checkout")
                .headSha("0ae7b93")
                .author(ActorDto.builder().login(login).type(type).build());
    }

    @Test
    void humanPrWithoutStoryIsBlocked() {
        PullRequestEventDto human = pr("dev1", "User").build();
        assertThat(blocking.decide(human)).isEqualTo(NoStoryDecision.BLOCK);

        CheckRunRequestDto check = blocking.noStoryCheck(human);
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(check.getName()).isEqualTo("GateMarshal");
        assertThat(check.getHeadSha()).isEqualTo("0ae7b93");
        assertThat(check.getTitle()).isEqualTo("Story key missing");
        assertThat(check.getSummary())
                .contains("cannot be merged yet")
                .contains("`CHK-`, `PAY-`, `REF-`")
                .contains("CHK-118: ").contains("story/chk-118-")
                .contains("`no-story` label");
    }

    @Test
    void botPrIsNotBlocked() {
        PullRequestEventDto bot = pr("dependabot[bot]", "Bot").title("Bump jackson from 3.1.8 to 3.1.9").build();
        assertThat(blocking.decide(bot)).isEqualTo(NoStoryDecision.BOT_AUTHOR);
        CheckRunRequestDto check = blocking.noStoryCheck(bot);
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(check.getTitle()).isEqualTo("No story linked (bot PR)");
    }

    @Test
    void noStoryLabelLetsItThroughInAnyCase() {
        PullRequestEventDto labelled = pr("dev1", "User").label("docs").label("No-Story").build();
        assertThat(blocking.decide(labelled)).isEqualTo(NoStoryDecision.NO_STORY_LABEL);
        CheckRunRequestDto check = blocking.noStoryCheck(labelled);
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(check.getTitle()).isEqualTo("No story linked (no-story label)");
        assertThat(check.getSummary()).contains("Remove the label");
    }

    @Test
    void otherLabelsDoNotUnblock() {
        assertThat(blocking.decide(pr("dev1", "User").label("bug").build())).isEqualTo(NoStoryDecision.BLOCK);
    }

    @Test
    void blockingCanBeTurnedOff() {
        PullRequestEventDto human = pr("dev1", "User").build();
        assertThat(notBlocking.decide(human)).isEqualTo(NoStoryDecision.NOT_REQUIRED);
        CheckRunRequestDto check = notBlocking.noStoryCheck(human);
        assertThat(check.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(check.getTitle()).isEqualTo("No story linked");
        assertThat(check.getSummary()).contains("does not block the merge");
    }
}
