package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.claude.ClaudeException;
import com.gatemarshal.context.ContextBuilder;
import com.gatemarshal.context.DriftContextDto;
import com.gatemarshal.github.api.GitHubAppJwtFactory;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunDto;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;
import com.gatemarshal.github.dto.PullRequestDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.story.StoryIdExtractor;
import com.gatemarshal.story.StoryPolicy;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.TrackerClient;
import com.gatemarshal.tracker.TrackerException;

class DriftCheckHandlerTests {

    private static final RepoRefDto REPO = RepoRefDto.builder().owner("sudharsan-g").name("payment-service").installationId(42).build();
    private static final String SHA = "0ae7b939a7e70ed301c5257792d55c1c67de58c9";

    private GitHubClient github;
    private GitHubAppJwtFactory credentials;
    private TrackerClient tracker;
    private ContextBuilder contextBuilder;
    private DriftCheckHandler handler;
    private com.gatemarshal.approval.ApprovalService approvals;
    private com.gatemarshal.ledger.LedgerWriter ledgerWriter;
    private final com.gatemarshal.audit.AuditLog audit = com.gatemarshal.audit.AuditLog.inMemory(java.time.Clock.systemUTC());

    @BeforeEach
    void setUp() {
        github = mock(GitHubClient.class);
        credentials = mock(GitHubAppJwtFactory.class);
        when(credentials.isConfigured()).thenReturn(true);
        when(github.createCheckRun(eq(REPO), any())).thenReturn(CheckRunDto.builder().id(777).build());
        tracker = mock(TrackerClient.class);
        contextBuilder = mock(ContextBuilder.class);
        approvals = mock(com.gatemarshal.approval.ApprovalService.class);
        ledgerWriter = mock(com.gatemarshal.ledger.LedgerWriter.class);
        when(tracker.getDescription()).thenReturn("Jira (https://shop.atlassian.test)");
        StoryIdExtractor storyIds = new StoryIdExtractor("PAY,CHK,REF");
        handler = new DriftCheckHandler(github, credentials, storyIds, new StoryPolicy(true, storyIds),
                new SampleDriftChecker("prompts/samples"), new BaseBranchPolicy("demo/without-gatemarshal"), tracker, contextBuilder,
                new DriftStateCodec("test-secret"), approvals, ledgerWriter, audit, new com.gatemarshal.claude.DriftPrompt("prompts"));
    }

    private static PullRequestEventDto.PullRequestEventDtoBuilder pr(String title) {
        return PullRequestEventDto.builder()
                .deliveryId("d-1").action("opened").repo(REPO).number(3).title(title)
                .headRef("story/payment-faster-checkout").headSha(SHA).baseRef("main")
                .author(ActorDto.builder().login("dev1").type("User").build());
    }

    private CheckRunRequestDto createdCheck() {
        ArgumentCaptor<CheckRunRequestDto> created = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github).createCheckRun(eq(REPO), created.capture());
        return created.getValue();
    }

    private CheckRunRequestDto completedCheck() {
        ArgumentCaptor<CheckRunRequestDto> updated = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github).updateCheckRun(eq(REPO), eq(777L), updated.capture());
        return updated.getValue();
    }

    @Test
    void driftFailsTheCheckAndPostsTheComment() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        CheckRunRequestDto created = createdCheck();
        assertThat(created.getName()).isEqualTo("GateMarshal");
        assertThat(created.getHeadSha()).isEqualTo(SHA);
        assertThat(created.getStatus()).isEqualTo(CheckRunStatus.IN_PROGRESS);
        assertThat(created.getTitle()).isEqualTo("Checking against PAY-9");
        assertThat(created.getExternalId()).isEqualTo("d-1");

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(done.getTitle()).isEqualTo("1 drift from PAY-9");

        ArgumentCaptor<String> comment = ArgumentCaptor.forClass(String.class);
        verify(github).upsertPullRequestComment(eq(REPO), eq(3), comment.capture());
        assertThat(comment.getValue()).contains("A payment is still tried at most 3 times in total.");

        // T23: the button is offered and the comment keeps the result, so a reviewer can accept it later.
        assertThat(done.getActions()).extracting(a -> a.getIdentifier()).containsExactly("accept");
        DriftCheckState state = new DriftStateCodec("test-secret").read(comment.getValue()).orElseThrow();
        assertThat(state.getHeadSha()).isEqualTo(SHA);
        assertThat(state.getCheckRunId()).isEqualTo(777);
        assertThat(state.getStoryKey()).isEqualTo("PAY-9");
        assertThat(state.openDrifts()).containsExactly(1);

        // T41: the check is in the audit log.
        assertThat(audit.recent(null, null, null, 10)).singleElement().satisfies(e -> {
            assertThat(e.getType()).isEqualTo(com.gatemarshal.audit.AuditEventType.CHECK);
            assertThat(e.getRepo()).isEqualTo("sudharsan-g/payment-service");
            assertThat(e.getPullRequest()).isEqualTo(3);
            assertThat(e.getStoryKey()).isEqualTo("PAY-9");
            assertThat(e.getHeadSha()).isEqualTo(SHA);
            assertThat(e.getOutcome()).isEqualTo("drift");
            assertThat(e.getSummary()).startsWith("1 drift from PAY-9");
            assertThat(e.getAt()).isNotNull();
            // The run keeps the prompt as sent and the result posted.
            com.gatemarshal.audit.CheckRunRecordDto run = audit.findRun(e.getRunId()).orElseThrow();
            assertThat(run.getSystem()).startsWith("You are GateMarshal's drift checker.");
            assertThat(run.getUser()).startsWith("<ledger_rules>").contains("<story key=\"PAY-9\">",
                    "<title>PAY-9: Back off on gateway timeouts</title>");
            assertThat(run.getVerdict()).isEqualTo("drift");
            assertThat(run.getAnswer()).isNotNull();
            assertThat(run.getEngine()).isNotBlank();
        });
        assertThat(audit.runs("sudharsan-g/payment-service", 3, 10)).singleElement()
                .satisfies(run -> assertThat(run.getUser()).isNull());
    }

    @Test
    void aPushKeepsTheAcceptOfTheSameDrift() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());
        ArgumentCaptor<String> first = ArgumentCaptor.forClass(String.class);
        verify(github).upsertPullRequestComment(eq(REPO), eq(3), first.capture());
        DriftStateCodec codec = new DriftStateCodec("test-secret");
        DriftCheckState checked = codec.read(first.getValue()).orElseThrow();
        DriftCheckState accepted = checked.toBuilder().acceptance(DriftCheckState.Acceptance.builder().drift(1)
                .title(checked.getDrifts().get(0).getTitle()).by("tl").reason("agreed with the PO").at("t").commit(SHA).build()).build();
        when(github.getGateMarshalComment(REPO, 3)).thenReturn(Optional.of(
                com.gatemarshal.github.dto.IssueCommentDto.builder().id(5).body(codec.commentBody(accepted, REPO, 3)).build()));

        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").headSha("bbbbbbb0000").build());

        ArgumentCaptor<CheckRunRequestDto> runs = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github, org.mockito.Mockito.times(2)).updateCheckRun(eq(REPO), anyLong(), runs.capture());
        CheckRunRequestDto second = runs.getValue();
        assertThat(second.getConclusion()).isEqualTo(CheckRunConclusion.SUCCESS);
        assertThat(second.getTitle()).isEqualTo("1 drift from PAY-9, all accepted");
        ArgumentCaptor<String> comments = ArgumentCaptor.forClass(String.class);
        verify(github, org.mockito.Mockito.times(2)).upsertPullRequestComment(eq(REPO), eq(3), comments.capture());
        assertThat(comments.getValue()).contains("✅ **Accepted** by @tl on `" + SHA.substring(0, 7) + "`: agreed with the PO");
        assertThat(codec.read(comments.getValue()).orElseThrow().getHeadSha()).isEqualTo("bbbbbbb0000");
    }

    @Test
    void commandsAndTheAcceptButtonGoToApprovals() {
        var command = com.gatemarshal.github.dto.PullRequestCommentEventDto.builder().repo(REPO).pullRequestNumber(3)
                .body("/gatemarshal accept 1 ok").commenter(ActorDto.builder().login("tl").type("User").build()).build();
        handler.onCommand(command);
        verify(approvals).onCommand(command);

        CheckRunActionEventDto button = CheckRunActionEventDto.builder().repo(REPO).checkRunId(777).headSha(SHA)
                .actionIdentifier("accept").pullRequestNumbers(List.of(3))
                .sender(ActorDto.builder().login("tl").type("User").build()).build();
        handler.onCheckRunAction(button);
        verify(approvals).onAcceptButton(button);
    }

    @Test
    void unknownStoryKeyBlocksWithStoryNotFound() {
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.findStory("PAY-99")).thenReturn(Optional.empty());

        handler.onPullRequestUpdated(pr("PAY-99: Back off on gateway timeouts").build());

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(done.getTitle()).isEqualTo("Story PAY-99 not found");
        assertThat(done.getSummary()).contains("Jira (https://shop.atlassian.test)");
        verify(github, never()).upsertPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void storyFoundInTheTrackerIsChecked() {
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.findStory("PAY-9")).thenReturn(Optional.of(StoryDto.builder()
                .key("PAY-9").summary("Back off on payment gateway timeouts").status("Done").statusCategory("done")
                .epicKey("PAY-5").sprintName("Sprint 6").build()));

        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        assertThat(completedCheck().getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        verify(github).upsertPullRequestComment(eq(REPO), eq(3), anyString());
    }

    @Test
    void trackerErrorCompletesTheCheckAsNeutral() {
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.findStory("PAY-9")).thenThrow(new TrackerException("Jira GET failed: HTTP 401", 401, null));

        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(done.getTitle()).isEqualTo("GateMarshal could not read PAY-9");
        assertThat(done.getSummary()).contains("HTTP 401");
        assertThat(audit.recent(null, null, null, 10)).singleElement().satisfies(e -> {
            assertThat(e.getType()).isEqualTo(com.gatemarshal.audit.AuditEventType.CHECK_FAILED);
            assertThat(e.getRunId()).isNull();
            assertThat(e.getStoryKey()).isEqualTo("PAY-9");
            assertThat(e.getReason()).contains("HTTP 401");
        });
    }

    @Test
    void claudeWithoutAUsableAnswerCompletesTheCheckAsNeutral() {
        DriftChecker failing = mock(DriftChecker.class);
        when(failing.check(any())).thenThrow(new ClaudeException("Claude gave no usable answer after 2 attempts: stop reason refusal"));
        StoryIdExtractor storyIds = new StoryIdExtractor("PAY,CHK,REF");
        DriftCheckHandler withClaude = new DriftCheckHandler(github, credentials, storyIds, new StoryPolicy(true, storyIds),
                failing, new BaseBranchPolicy(""), tracker, contextBuilder, new DriftStateCodec("test-secret"), approvals, ledgerWriter, audit, new com.gatemarshal.claude.DriftPrompt("prompts"));

        withClaude.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(done.getTitle()).isEqualTo("GateMarshal could not get an answer from Claude");
        verify(github, never()).upsertPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void claudeGetsTheDiffFilesAndLedgerRules() {
        DriftChecker claude = mock(DriftChecker.class);
        when(claude.needsContext()).thenReturn(true);
        when(claude.check(any())).thenReturn(Optional.empty());
        when(claude.getDescription()).thenReturn("Claude");
        when(contextBuilder.build(eq(REPO), eq(3), eq(SHA), anyString())).thenReturn(DriftContextDto.builder()
                .diff("the diff").changedFiles("the files").ledgerRules("[]").build());
        StoryIdExtractor storyIds = new StoryIdExtractor("PAY,CHK,REF");
        DriftCheckHandler withClaude = new DriftCheckHandler(github, credentials, storyIds, new StoryPolicy(true, storyIds),
                claude, new BaseBranchPolicy(""), tracker, contextBuilder, new DriftStateCodec("test-secret"), approvals, ledgerWriter, audit, new com.gatemarshal.claude.DriftPrompt("prompts"));

        withClaude.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        ArgumentCaptor<DriftCheckRequestDto> sent = ArgumentCaptor.forClass(DriftCheckRequestDto.class);
        verify(claude).check(sent.capture());
        assertThat(sent.getValue().getDiff()).isEqualTo("the diff");
        assertThat(sent.getValue().getChangedFiles()).isEqualTo("the files");
        assertThat(sent.getValue().getLedgerRules()).isEqualTo("[]");
    }

    @Test
    void claudeFindingsWithMadeUpCodeDoNotBlockTheMerge() {
        DriftChecker claude = mock(DriftChecker.class);
        when(claude.needsContext()).thenReturn(true);
        when(claude.getDescription()).thenReturn("Claude");
        String file = "src/main/java/com/shopflow/payment/PaymentService.java";
        when(claude.check(any())).thenReturn(Optional.of(DriftResult.parse("""
                {"verdict":"drift","summary":"s","story":{"key":"PAY-9","title":"t"},
                 "vague_story":{"is_vague":false,"reason":null,"questions":[]},"rules":[],"matches":[],
                 "drifts":[{"type":"extra","rule_key":null,"title":"Retries forever","story_quote":null,
                   "code_ref":{"file":"%s","line_start":4,"line_end":4,"snippet":"while (true) retry();"},
                   "explanation":"e","confidence":"high"}],"release_note":"r"}""".formatted(file))));
        when(contextBuilder.build(eq(REPO), eq(3), eq(SHA), anyString())).thenReturn(DriftContextDto.builder()
                .diff("d").changedFiles("f").ledgerRules("[]")
                .fileContent(file, "class PaymentService {\n    static final int MAX_ATTEMPTS = 3;\n}\n").build());
        StoryIdExtractor storyIds = new StoryIdExtractor("PAY,CHK,REF");
        DriftCheckHandler withClaude = new DriftCheckHandler(github, credentials, storyIds, new StoryPolicy(true, storyIds),
                claude, new BaseBranchPolicy(""), tracker, contextBuilder, new DriftStateCodec("test-secret"), approvals, ledgerWriter, audit, new com.gatemarshal.claude.DriftPrompt("prompts"));

        withClaude.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(done.getTitle()).isEqualTo("Could not verify the drifts from PAY-9");
        ArgumentCaptor<String> comment = ArgumentCaptor.forClass(String.class);
        verify(github).upsertPullRequestComment(eq(REPO), eq(3), comment.capture());
        assertThat(comment.getValue()).contains("Not counted: GateMarshal could not verify 1 finding");
    }

    @Test
    void samplesDoNotFetchTheDiff() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        verifyNoInteractions(contextBuilder);
    }

    @Test
    void prIntoAnIgnoredBaseBranchIsNotChecked() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").baseRef("demo/without-gatemarshal").build());

        verify(github, never()).createCheckRun(any(), any());
        verify(github, never()).upsertPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void noStoryKeyPostsTheBlockingCheckWithoutAComment() {
        handler.onPullRequestUpdated(pr("Story/payment faster checkout").build());

        assertThat(createdCheck().getTitle()).isEqualTo("Looking for the story");
        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        assertThat(done.getTitle()).isEqualTo("Story key missing");
        assertThat(done.getName()).isNull();
        assertThat(done.getHeadSha()).isNull();
        verify(github, never()).upsertPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void storyWithoutAResultIsNeutral() {
        handler.onPullRequestUpdated(pr("REF-101: Approve small refunds instantly").build());

        CheckRunRequestDto done = completedCheck();
        assertThat(done.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(done.getTitle()).isEqualTo("No drift check for REF-101 yet");
        verify(github, never()).upsertPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void failureDuringTheCheckCompletesItAsNeutral() {
        when(github.upsertPullRequestComment(any(), anyInt(), anyString())).thenThrow(new IllegalStateException("boom"));
        handler.onPullRequestUpdated(pr("PAY-9: Back off").build());

        ArgumentCaptor<CheckRunRequestDto> updates = ArgumentCaptor.forClass(CheckRunRequestDto.class);
        verify(github, org.mockito.Mockito.times(2)).updateCheckRun(eq(REPO), eq(777L), updates.capture());
        CheckRunRequestDto last = updates.getAllValues().get(1);
        assertThat(last.getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
        assertThat(last.getTitle()).isEqualTo("GateMarshal could not finish the check");
        assertThat(last.getSummary()).contains("Re-run").doesNotContain("boom");
    }

    @Test
    void failureToCreateTheCheckStopsQuietly() {
        when(github.createCheckRun(any(), any())).thenThrow(new IllegalStateException("no network"));
        handler.onPullRequestUpdated(pr("PAY-9: Back off").build());
        verify(github, never()).updateCheckRun(any(), anyLong(), any());
    }

    @Test
    void draftsAreSkipped() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off").draft(true).build());
        verifyNoInteractions(github);
    }

    @Test
    void withoutAppCredentialsItOnlyLogs() {
        when(credentials.isConfigured()).thenReturn(false);
        handler.onPullRequestUpdated(pr("PAY-9: Back off").build());
        verifyNoInteractions(github);
    }

    @Test
    void rerunLoadsThePullRequestAsItIsNow() {
        when(github.getPullRequest(REPO, 3)).thenReturn(PullRequestDto.builder()
                .number(3).title("PAY-7: Limit payment retries to 3").headRef("story/payment-retry-limit")
                .headSha(SHA).baseRef("main").authorLogin("dev1").authorType("User").build());

        handler.onRecheckRequested(CheckRunActionEventDto.builder()
                .deliveryId("d-2").action("rerequested").repo(REPO).checkRunId(5).headSha(SHA)
                .pullRequestNumbers(List.of(3)).sender(ActorDto.builder().login("lead").type("User").build())
                .build());

        assertThat(createdCheck().getTitle()).isEqualTo("Checking against PAY-7");
        assertThat(completedCheck().getConclusion()).isEqualTo(CheckRunConclusion.SUCCESS);
    }

    @Test
    void rerunOfALabelledPrKeepsTheLabel() {
        when(github.getPullRequest(REPO, 3)).thenReturn(PullRequestDto.builder()
                .number(3).title("Bump a library").headRef("chore/bump").headSha(SHA).baseRef("main")
                .authorLogin("dev1").authorType("User").label("no-story").build());

        handler.onRecheckRequested(CheckRunActionEventDto.builder()
                .repo(REPO).headSha(SHA).pullRequestNumbers(List.of(3))
                .sender(ActorDto.builder().login("lead").type("User").build()).build());

        assertThat(completedCheck().getConclusion()).isEqualTo(CheckRunConclusion.NEUTRAL);
    }

    // ---- T42: robustness ----

    private com.gatemarshal.github.dto.IssueCommentDto commentFromFirstCheck() {
        ArgumentCaptor<String> first = ArgumentCaptor.forClass(String.class);
        verify(github).upsertPullRequestComment(eq(REPO), eq(3), first.capture());
        return com.gatemarshal.github.dto.IssueCommentDto.builder().id(5).body(first.getValue()).build();
    }

    @Test
    void aTitleEditThatKeepsTheStoryIsNotCheckedAgain() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());
        com.gatemarshal.github.dto.IssueCommentDto comment = commentFromFirstCheck();
        when(github.getGateMarshalComment(REPO, 3)).thenReturn(Optional.of(comment));

        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts (typo fixed)").action("edited")
                .editedField("title").build());

        verify(github, times(1)).createCheckRun(eq(REPO), any());
    }

    @Test
    void anEditToAnotherStoryOrBaseIsCheckedAgain() {
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());
        com.gatemarshal.github.dto.IssueCommentDto comment = commentFromFirstCheck();
        when(github.getGateMarshalComment(REPO, 3)).thenReturn(Optional.of(comment));

        handler.onPullRequestUpdated(pr("PAY-4: Retry declined payments").action("edited").editedField("title").build());
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").action("edited").editedField("base").build());

        verify(github, times(3)).createCheckRun(eq(REPO), any());
    }

    @Test
    void aSecondEventForTheSameCommitWhileCheckingIsSkipped() {
        PullRequestEventDto opened = pr("PAY-9: Back off on gateway timeouts").build();
        // GitHub sends "opened" and "edited" a moment apart; the second arrives while the first is checking.
        when(github.createCheckRun(eq(REPO), any())).thenAnswer(call -> {
            handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").deliveryId("d-2").action("edited").build());
            return CheckRunDto.builder().id(777).build();
        });

        handler.onPullRequestUpdated(opened);

        verify(github, times(1)).createCheckRun(eq(REPO), any());
        verify(github, times(1)).upsertPullRequestComment(eq(REPO), eq(3), anyString());

        // Once it finishes, a later push of the same commit (a re-run) is checked again.
        when(github.createCheckRun(eq(REPO), any())).thenReturn(CheckRunDto.builder().id(777).build());
        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").deliveryId("d-3").action("rerequested").build());
        verify(github, times(2)).createCheckRun(eq(REPO), any());
    }

    @Test
    void aResultOvertakenByANewerPushLeavesTheCommentAlone() {
        when(github.getPullRequest(REPO, 3)).thenReturn(com.gatemarshal.github.dto.PullRequestDto.builder()
                .number(3).headSha("ccccccc1111").build());

        handler.onPullRequestUpdated(pr("PAY-9: Back off on gateway timeouts").build());

        assertThat(completedCheck().getConclusion()).isEqualTo(CheckRunConclusion.FAILURE);
        verify(github, never()).upsertPullRequestComment(eq(REPO), eq(3), anyString());
        assertThat(audit.recent(null, null, null, 10)).singleElement().satisfies(e -> {
            assertThat(e.getSummary()).contains("superseded by ccccccc");
            assertThat(e.getRunId()).isNotNull();
        });
    }
}
