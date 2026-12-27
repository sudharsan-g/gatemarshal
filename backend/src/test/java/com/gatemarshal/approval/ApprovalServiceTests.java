package com.gatemarshal.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.drift.DriftStateCodec;
import com.gatemarshal.drift.Pay12Fixture;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestDto;

class ApprovalServiceTests {

    private static final int PR = 11;

    private GitHubClient github;
    private com.gatemarshal.tracker.TrackerClient tracker;
    private com.gatemarshal.ledger.LedgerWriter ledger;
    private DriftStateCodec codec;
    private ApprovalService approvals;
    private final List<String> replies = new ArrayList<>();
    /** GateMarshal's comment as GitHub holds it; upserts replace it. */
    private String stored;

    @BeforeEach
    void setUp() {
        github = mock(GitHubClient.class);
        codec = new DriftStateCodec("webhook-secret");
        tracker = mock(com.gatemarshal.tracker.TrackerClient.class);
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.getDescription()).thenReturn("Jira (https://example.atlassian.net)");
        ledger = mock(com.gatemarshal.ledger.LedgerWriter.class);
        approvals = new ApprovalService(github, new ReviewerConfigLoader(github), codec, tracker, ledger,
                Clock.fixed(Instant.parse("2027-01-07T10:00:00Z"), ZoneOffset.UTC));
        when(github.getPullRequest(Pay12Fixture.REPO, PR)).thenReturn(PullRequestDto.builder()
                .number(PR).headSha(Pay12Fixture.SHA).baseRef("main").authorLogin("sudharsan-g").labels(List.of())
                .htmlUrl("https://github.com/sudharsan-g/payment-service/pull/11").build());
        when(github.getFileContent(Pay12Fixture.REPO, ".gatemarshal.yml", "main"))
                .thenReturn(Optional.of("reviewers:\n  - tech-lead\n"));
        stored = codec.commentBody(Pay12Fixture.state(), Pay12Fixture.REPO, PR);
        when(github.getGateMarshalComment(Pay12Fixture.REPO, PR))
                .thenAnswer(i -> Optional.of(IssueCommentDto.builder().id(5).body(stored).build()));
        when(github.upsertPullRequestComment(eq(Pay12Fixture.REPO), eq(PR), anyString())).thenAnswer(i -> {
            stored = i.getArgument(2);
            return IssueCommentDto.builder().id(5).body(stored).build();
        });
        when(github.postPullRequestComment(eq(Pay12Fixture.REPO), eq(PR), anyString())).thenAnswer(i -> {
            replies.add(i.getArgument(2));
            return IssueCommentDto.builder().id(6).build();
        });
    }

    private void comment(String login, String body) {
        approvals.onCommand(PullRequestCommentEventDto.builder().deliveryId("d").repo(Pay12Fixture.REPO)
                .pullRequestNumber(PR).commentId(1).body(body)
                .commenter(ActorDto.builder().login(login).type("User").build()).build());
    }

    private String lastReply() {
        return replies.get(replies.size() - 1);
    }

    private DriftCheckState state() {
        return codec.read(stored).orElseThrow();
    }

    @Test
    void theTechLeadAcceptsOneDriftThenTheOtherAndTheCheckTurnsGreen() {
        comment("tech-lead", "/gatemarshal accept 2 support finds payments by order number for now");

        ArgumentCaptor<CheckRunRequestDto> run = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github).updateCheckRun(eq(Pay12Fixture.REPO), eq(9001L), run.capture());
        assertThat(run.getValue().getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(run.getValue().getTitle()).isEqualTo("2 drifts from PAY-12, 1 accepted");
        assertThat(state().acceptanceOf(2).orElseThrow().getBy()).isEqualTo("tech-lead");
        assertThat(state().acceptanceOf(2).orElseThrow().getAt()).isEqualTo("2027-01-07T10:00:00Z");
        assertThat(stored).contains("✅ **Accepted** by @tech-lead: support finds payments by order number for now");
        assertThat(lastReply()).contains("Drift 2 (Transaction ID is made from the order number) accepted by @tech-lead")
                .contains("1 drift is still open");

        // With one drift left, the number can be left out.
        comment("tech-lead", "/gatemarshal accept checkout moves to the new field in CHK-16");
        ArgumentCaptor<CheckRunRequestDto> second = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github, org.mockito.Mockito.times(2)).updateCheckRun(eq(Pay12Fixture.REPO), eq(9001L), second.capture());
        assertThat(second.getValue().getConclusion()).isEqualTo(CheckRunConclusion.SUCCESS);
        assertThat(second.getValue().getTitle()).isEqualTo("2 drifts from PAY-12, all accepted");
        assertThat(lastReply()).contains("Every drift is accepted, so the GateMarshal check passes.");
    }

    @Test
    void anAcceptIsNotedOnTheStory() {
        comment("tech-lead", "/gatemarshal accept 2 support finds payments by order number for now");
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(tracker).addComment(eq("PAY-12"), text.capture());
        assertThat(text.getValue()).isEqualTo("""
                Accepted drift: Transaction ID is made from the order number

                Approved in payment-service PR #11 by @tech-lead on 2027-01-07.

                Reason: support finds payments by order number for now

                The story says: "show the transaction ID"

                https://github.com/sudharsan-g/payment-service/pull/11""");
        assertThat(lastReply()).endsWith("Noted on PAY-12.");
    }

    @Test
    void theAcceptStandsWhenJiraIsDown() {
        org.mockito.Mockito.doThrow(new com.gatemarshal.tracker.TrackerException("Cannot reach Jira", 0, null))
                .when(tracker).addComment(anyString(), anyString());
        comment("tech-lead", "/gatemarshal accept 2 support finds payments by order number for now");
        verify(github).updateCheckRun(eq(Pay12Fixture.REPO), eq(9001L), any());
        assertThat(state().acceptanceOf(2)).isPresent();
        assertThat(lastReply()).contains("accepted by @tech-lead")
                .contains("couldn't note this on PAY-12 (Jira (https://example.atlassian.net) didn't answer); the accept still stands.");
    }

    @Test
    void withoutATrackerNothingIsNoted() {
        when(tracker.isConfigured()).thenReturn(false);
        comment("tech-lead", "/gatemarshal accept 2 fine");
        verify(tracker, never()).addComment(anyString(), anyString());
        assertThat(lastReply()).doesNotContain("Noted on");
    }

    @Test
    void refusalsAndCarriedAcceptsAreNotNoted() {
        comment("sudharsan-g", "/gatemarshal accept 2 looks fine");
        comment("tech-lead", "/gatemarshal accept 2");
        verify(tracker, never()).addComment(anyString(), anyString());
    }

    @Test
    void rulesAreConfirmedOnlyAfterTheMerge() {
        comment("tech-lead", "/gatemarshal confirm all");
        assertThat(lastReply()).contains("rules are confirmed after the merge");
        verify(ledger, never()).reviewRules(any(), anyInt(), any());
    }

    @Test
    void aConfirmOnAMergedPrGoesToTheLedger() {
        when(github.getPullRequest(Pay12Fixture.REPO, PR)).thenReturn(PullRequestDto.builder().number(PR).merged(true)
                .headSha(Pay12Fixture.SHA).baseRef("main").authorLogin("sudharsan-g").labels(List.of()).build());
        when(ledger.reviewRules(eq(Pay12Fixture.REPO), eq(PR), any())).thenReturn("Recorded in the ledger: x");
        comment("tech-lead", "/gatemarshal confirm confirmation.transaction_id as A paid order's transaction ID is txn- plus the order number");
        ArgumentCaptor<com.gatemarshal.ledger.RuleReview.Request> req = ArgumentCaptor.forClass(com.gatemarshal.ledger.RuleReview.Request.class);
        verify(ledger).reviewRules(eq(Pay12Fixture.REPO), eq(PR), req.capture());
        assertThat(req.getValue().getRuleKeys()).containsExactly("confirmation.transaction_id");
        assertThat(req.getValue().getStatement()).isEqualTo("A paid order's transaction ID is txn- plus the order number");
        assertThat(req.getValue().getPullRequestUrl()).isEqualTo("https://github.com/sudharsan-g/payment-service/pull/11");
        assertThat(req.getValue().getBy()).isEqualTo("tech-lead");
        assertThat(req.getValue().isDrop()).isFalse();
        assertThat(lastReply()).isEqualTo("Recorded in the ledger: x");
    }

    @Test
    void theAuthorCannotConfirmTheirOwnRules() {
        comment("sudharsan-g", "/gatemarshal confirm all");
        assertThat(lastReply()).contains("you opened this PR");
        verify(ledger, never()).reviewRules(any(), anyInt(), any());
    }

    @Test
    void thePrAuthorCannotAccept() {
        comment("sudharsan-g", "/gatemarshal accept 2 looks fine to me");
        assertThat(lastReply()).contains("you opened this PR").contains("@tech-lead");
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void someoneNotListedCannotAccept() {
        comment("dev-two", "/gatemarshal accept 2 fine");
        assertThat(lastReply()).contains("only the reviewers in `.gatemarshal.yml`");
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void withoutAConfigFileNobodyCanAccept() {
        when(github.getFileContent(Pay12Fixture.REPO, ".gatemarshal.yml", "main")).thenReturn(Optional.empty());
        comment("tech-lead", "/gatemarshal accept 2 fine");
        assertThat(lastReply()).contains("Nobody can accept drifts in this repo yet");
    }

    @Test
    void aReasonIsRequired() {
        comment("tech-lead", "/gatemarshal accept 2");
        assertThat(lastReply()).contains("a reason is required").contains("`/gatemarshal accept 2 <reason>`");
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void withTwoOpenDriftsTheNumberIsRequired() {
        comment("tech-lead", "/gatemarshal accept all good");
        assertThat(lastReply()).contains("say which drift").contains("1. Payment response format changed")
                .contains("2. Transaction ID is made from the order number");
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void aWrongNumberOrASecondAcceptIsAnswered() {
        comment("tech-lead", "/gatemarshal accept 5 fine");
        assertThat(lastReply()).contains("there is no drift 5").contains("1 to 2");
        comment("tech-lead", "/gatemarshal accept 2 fine");
        comment("tech-lead", "/gatemarshal accept 2 again");
        assertThat(lastReply()).contains("drift 2 is already accepted by @tech-lead");
    }

    @Test
    void aResultForAnOlderCommitCannotBeAccepted() {
        when(github.getPullRequest(Pay12Fixture.REPO, PR)).thenReturn(PullRequestDto.builder()
                .number(PR).headSha("bbbbbbb000").baseRef("main").authorLogin("sudharsan-g").labels(List.of()).build());
        comment("tech-lead", "/gatemarshal accept 2 fine");
        assertThat(lastReply()).contains("result is for an older commit").contains("`bbbbbbb`");
    }

    @Test
    void anEditedOrMissingStateIsNotAccepted() {
        stored = stored.replace("<!-- gatemarshal:state ", "<!-- gatemarshal:state x");
        comment("tech-lead", "/gatemarshal accept 2 fine");
        assertThat(lastReply()).contains("no result it can accept").contains("Re-run");
    }

    @Test
    void needsClarificationCannotBeAccepted() {
        DriftCheckState clarify = Pay12Fixture.state().toBuilder()
                .result(DriftResult.parse(Pay12Fixture.JSON.replace("\"verdict\":\"drift\"", "\"verdict\":\"needs_clarification\""))).build();
        stored = codec.commentBody(clarify, Pay12Fixture.REPO, PR);
        comment("tech-lead", "/gatemarshal accept 1 fine");
        assertThat(lastReply()).contains("needs answers from the story owner");
    }

    @Test
    void unknownCommandsAndRejectGetTheValidCommands() {
        comment("dev-two", "/gatemarshal acept 2 fine");
        assertThat(lastReply()).contains("doesn't know `/gatemarshal acept`").contains("/gatemarshal accept <drift number> <reason>");
        comment("dev-two", "/gatemarshal reject 1");
        assertThat(lastReply()).contains("There is no reject");
        comment("dev-two", "/gatemarshal help");
        assertThat(lastReply()).contains("GateMarshal commands");
        verify(github, never()).getPullRequest(any(), anyInt());
    }

    @Test
    void theButtonShowsAReviewerTheCommand() {
        approvals.onAcceptButton(CheckRunActionEventDto.builder().deliveryId("d").action("requested_action")
                .repo(Pay12Fixture.REPO).checkRunId(9001).headSha(Pay12Fixture.SHA).actionIdentifier("accept")
                .pullRequestNumbers(List.of(PR)).sender(ActorDto.builder().login("tech-lead").type("User").build()).build());
        assertThat(lastReply()).contains("@tech-lead, to accept a drift, reply here with `/gatemarshal accept <drift number> <reason>`")
                .contains("1. Payment response format changed");
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void theButtonRefusesTheAuthor() {
        approvals.onAcceptButton(CheckRunActionEventDto.builder().deliveryId("d").action("requested_action")
                .repo(Pay12Fixture.REPO).checkRunId(9001).headSha(Pay12Fixture.SHA).actionIdentifier("accept")
                .pullRequestNumbers(List.of(PR)).sender(ActorDto.builder().login("sudharsan-g").type("User").build()).build());
        assertThat(lastReply()).contains("you opened this PR");
    }
}
