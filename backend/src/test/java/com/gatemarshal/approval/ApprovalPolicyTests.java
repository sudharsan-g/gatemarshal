package com.gatemarshal.approval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.ActorDto;

class ApprovalPolicyTests {

    private static final ReviewerConfig TL = ReviewerConfig.parse("reviewers:\n  - tech-lead\n");

    private static ActorDto user(String login) {
        return ActorDto.builder().login(login).type("User").build();
    }

    @Test
    void aListedReviewerWhoIsNotTheAuthorMayAccept() {
        assertThat(ApprovalPolicy.refusal(user("Tech-Lead"), "dev-one", TL)).isEmpty();
    }

    @Test
    void theAuthorMayNotAcceptTheirOwnPrEvenAsReviewer() {
        assertThat(ApprovalPolicy.refusal(user("tech-lead"), "tech-lead", TL)).get().asString()
                .contains("you opened this PR");
    }

    @Test
    void someoneNotListedMayNot() {
        assertThat(ApprovalPolicy.refusal(user("dev-two"), "dev-one", TL)).get().asString()
                .contains("only the reviewers").contains("@tech-lead");
    }

    @Test
    void botsAndAiAgentsMayNot() {
        assertThat(ApprovalPolicy.refusal(ActorDto.builder().login("helper[bot]").type("Bot").build(), "dev-one", TL))
                .get().asString().contains("bots or AI agents");
        assertThat(ApprovalPolicy.refusal(user("Copilot"), "dev-one", TL)).get().asString().contains("AI agents");
    }

    @Test
    void withoutReviewersNobodyMay() {
        assertThat(ApprovalPolicy.refusal(user("tech-lead"), "dev-one", ReviewerConfig.none())).get().asString()
                .contains("Nobody can accept drifts in this repo yet");
        assertThat(ApprovalPolicy.refusal(user("tech-lead"), "dev-one", ReviewerConfig.parse("reviewers: x\n")))
                .get().asString().contains("until `.gatemarshal.yml` is fixed");
    }
}
