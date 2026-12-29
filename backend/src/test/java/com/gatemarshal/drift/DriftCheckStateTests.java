package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.gatemarshal.github.dto.CheckRunConclusion;

class DriftCheckStateTests {

    private final DriftStateCodec codec = new DriftStateCodec("webhook-secret");

    private static DriftCheckState withAccept(int drift) {
        return Pay12Fixture.state().toBuilder().acceptance(DriftCheckState.Acceptance.builder().drift(drift)
                .title("t").by("tech-lead").reason("support finds payments by order number for now")
                .at("2027-01-07T10:00:00Z").build()).build();
    }

    @Test
    void theStateSurvivesTheCommentRoundTrip() {
        String body = codec.commentBody(withAccept(2), Pay12Fixture.REPO, 11);
        DriftCheckState read = codec.read(body).orElseThrow();
        assertThat(read.getHeadSha()).isEqualTo(Pay12Fixture.SHA);
        assertThat(read.getCheckRunId()).isEqualTo(9001);
        assertThat(read.getDrifts()).hasSize(2);
        assertThat(read.acceptanceOf(2).orElseThrow().getReason()).isEqualTo("support finds payments by order number for now");
        assertThat(read.openDrifts()).containsExactly(1);
        assertThat(read.isAllAccepted()).isFalse();
    }

    @Test
    void theLargePrNoteSurvivesAnAccept() {
        DriftCheckState large = Pay12Fixture.state().toBuilder().contextNote("Large PR: Claude did not see all the changes in 2 files").build();
        DriftCheckState read = codec.read(codec.commentBody(large, Pay12Fixture.REPO, 11)).orElseThrow();
        assertThat(read.getContextNote()).isEqualTo("Large PR: Claude did not see all the changes in 2 files");
        // The comment re-drawn after an accept keeps it.
        assertThat(DriftReport.context(read, Pay12Fixture.REPO, 11).getContextNote()).startsWith("Large PR");
        assertThat(codec.read(codec.commentBody(Pay12Fixture.state(), Pay12Fixture.REPO, 11)).orElseThrow().getContextNote()).isNull();
    }

    @Test
    void anEditedStateIsNotBelieved() {
        String body = codec.commentBody(Pay12Fixture.state(), Pay12Fixture.REPO, 11);
        String forged = codec.commentBody(withAccept(1), Pay12Fixture.REPO, 11);
        // Someone with write access pastes the data of a state with an accept, but keeps the old signature.
        String data = forged.replaceAll("(?s).*<!-- gatemarshal:state ([^ ]+) .*", "$1");
        String sig = body.replaceAll("(?s).*<!-- gatemarshal:state [^ ]+ ([^ ]+) -->.*", "$1");
        String edited = body.replaceAll("<!-- gatemarshal:state [^ ]+ [^ ]+ -->", "<!-- gatemarshal:state " + data + " " + sig + " -->");
        assertThat(codec.read(edited)).isEmpty();
        // Another GateMarshal (another secret) cannot write a state this one believes.
        assertThat(new DriftStateCodec("other-secret").read(forged)).isEmpty();
        assertThat(codec.read(body)).isPresent();
        assertThat(Base64.getDecoder().decode(data)).isNotEmpty();
    }

    @Test
    void aCommentWithoutStateHasNone() {
        assertThat(codec.read("<!-- gatemarshal:drift-check -->\n## old comment")).isEmpty();
    }

    @Test
    void oneAcceptOfTwoStaysRedAndShowsIt() {
        DriftCheckState state = withAccept(2);
        var run = DriftReport.checkRun(state, Pay12Fixture.REPO, 11);
        assertThat(run.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(run.getTitle()).isEqualTo("2 drifts from PAY-12, 1 accepted");
        assertThat(run.getActions()).extracting(a -> a.getIdentifier()).containsExactly("accept");
        assertThat(run.getSummary()).contains("accepted by @tech-lead").contains("/gatemarshal accept <drift number> <reason>");

        String comment = DriftReport.comment(state, Pay12Fixture.REPO, 11);
        assertThat(comment).startsWith("## ❌ GateMarshal: 2 drifts from PAY-12, 1 accepted")
                .contains("✅ **Accepted** by @tech-lead: support finds payments by order number for now")
                .contains("**To accept a drift**");
    }

    @Test
    void allAcceptedPassesWithoutButton() {
        DriftCheckState state = withAccept(2).toBuilder().acceptance(DriftCheckState.Acceptance.builder().drift(1)
                .title("t").by("tech-lead").reason("checkout is updated in CHK-16").at("2027-01-07T10:05:00Z").build()).build();
        var run = DriftReport.checkRun(state, Pay12Fixture.REPO, 11);
        assertThat(run.getConclusion()).isEqualTo(CheckRunConclusion.SUCCESS);
        assertThat(run.getTitle()).isEqualTo("2 drifts from PAY-12, all accepted");
        assertThat(run.getActions()).isEmpty();
        assertThat(DriftReport.comment(state, Pay12Fixture.REPO, 11)).startsWith("## ✅ GateMarshal:")
                .doesNotContain("**To accept a drift**");
    }

    @Test
    void aFreshDriftCheckOffersTheAcceptButton() {
        var run = DriftReport.checkRun(Pay12Fixture.state(), Pay12Fixture.REPO, 11);
        assertThat(run.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(run.getTitle()).isEqualTo("2 drifts from PAY-12");
        assertThat(run.getActions()).hasSize(1);
        assertThat(run.getActions().get(0).getLabel().length()).isLessThanOrEqualTo(20);
        assertThat(run.getActions().get(0).getDescription().length()).isLessThanOrEqualTo(40);
    }
}
