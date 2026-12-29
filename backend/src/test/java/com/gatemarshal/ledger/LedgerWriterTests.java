package com.gatemarshal.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftStateCodec;
import com.gatemarshal.drift.Pay12Fixture;
import com.gatemarshal.github.api.GitHubApiException;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.TrackerClient;

class LedgerWriterTests {

    private static final RepoRefDto LEDGER = RepoRefDto.builder().owner("sudharsan-g").name("gatemarshal-ledger").installationId(42).build();
    private static final String LEDGER_HEAD = "1111111000000000000000000000000000000000";

    private GitHubClient github;
    private TrackerClient tracker;
    private DriftStateCodec codec;
    private LedgerWriter writer;
    private com.gatemarshal.audit.AuditLog audit;

    private static String fixture(String path) {
        try (InputStream in = LedgerWriterTests.class.getResourceAsStream("/ledger/" + path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        github = mock(GitHubClient.class);
        tracker = mock(TrackerClient.class);
        codec = new DriftStateCodec("secret");
        audit = com.gatemarshal.audit.AuditLog.inMemory(Clock.systemUTC());
        writer = new LedgerWriter(github, codec, tracker, Clock.fixed(Instant.parse("2027-01-07T10:00:00Z"), ZoneOffset.UTC),
                "sudharsan-g/gatemarshal-ledger", "main", "main", audit);
        DriftCheckState accepted = Pay12Fixture.state().toBuilder().acceptance(DriftCheckState.Acceptance.builder().drift(2)
                .title("t").by("sganes14").reason("support finds payments by order number for now").at("t").build()).build();
        storeComment(accepted);
        when(github.resolveCommit(LEDGER, "main")).thenReturn(LEDGER_HEAD);
        when(github.getFileContent(LEDGER, "ledger.json", LEDGER_HEAD)).thenReturn(Optional.of(fixture("ledger.json")));
        when(github.commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), anyMap(), anyString())).thenReturn("2222222abc");
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.findStory("PAY-12")).thenReturn(Optional.of(StoryDto.builder().key("PAY-12")
                .summary("Show payment details on the order confirmation page").description("Owner: Arjun Mehta.")
                .epicKey("PAY-5").sprintName("ShopFlow Sprint 8").build()));
    }

    private void storeComment(DriftCheckState state) {
        when(github.getGateMarshalComment(Pay12Fixture.REPO, 11)).thenReturn(Optional.of(IssueCommentDto.builder().id(5)
                .body(codec.commentBody(state, Pay12Fixture.REPO, 11)).build()));
    }

    private static PullRequestEventDto merged(String headSha, String base) {
        return PullRequestEventDto.builder().repo(Pay12Fixture.REPO).number(11).action("closed").merged(true)
                .headSha(headSha).baseRef(base).mergeCommitSha("3333333000").build();
    }

    @SuppressWarnings("unchecked")
    @Test
    void aMergeIsCommittedToTheLedgerAndLinkedOnThePr() {
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));

        ArgumentCaptor<Map<String, String>> files = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(github).commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), files.capture(), message.capture());
        assertThat(message.getValue()).isEqualTo("PAY-12: merged PR #11 (1 drift accepted, 1 open at merge)");
        assertThat(files.getValue()).containsKeys("ledger.json", "stories/2027/sprint-08/PAY-12.md", "services/payment-service.md");
        assertThat(files.getValue().get("stories/2027/sprint-08/PAY-12.md")).contains("## Story\n\nOwner: Arjun Mehta.");
        verify(github).postPullRequestComment(Pay12Fixture.REPO, 11, "Recorded in the ledger: [PAY-12: merged PR #11 "
                + "(1 drift accepted, 1 open at merge)](https://github.com/sudharsan-g/gatemarshal-ledger/commit/2222222abc)"
                + "\n\nNew rules waiting for a tech lead to confirm them: `confirmation.transaction_id`. Drift checks use them once "
                + "confirmed: a reviewer comments `/gatemarshal confirm all`, `/gatemarshal confirm <rule key>` (add "
                + "`as <rule in your words>` to reword it) or `/gatemarshal drop <rule key> <reason>`.");
        assertThat(audit.recent(null, null, null, 10)).singleElement().satisfies(e -> {
            assertThat(e.getType()).isEqualTo(com.gatemarshal.audit.AuditEventType.LEDGER);
            assertThat(e.getOutcome()).isEqualTo("recorded");
            assertThat(e.getStoryKey()).isEqualTo("PAY-12");
            assertThat(e.getSummary()).isEqualTo("PAY-12: merged PR #11 (1 drift accepted, 1 open at merge) "
                    + "(https://github.com/sudharsan-g/gatemarshal-ledger/commit/2222222abc)");
        });
    }

    @Test
    void whenTheLedgerMovesOnItReadsAgainAndRetries() {
        when(github.commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), anyMap(), anyString()))
                .thenThrow(new GitHubApiException("not a fast forward", 422, null)).thenReturn("2222222abc");
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        verify(github, times(2)).resolveCommit(LEDGER, "main");
        verify(github).postPullRequestComment(eq(Pay12Fixture.REPO), eq(11), any());
    }

    @Test
    void otherErrorsAreNotRetried() {
        when(github.commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), anyMap(), anyString()))
                .thenThrow(new GitHubApiException("forbidden", 403, null));
        assertThatThrownBy(() -> writer.onMerged(merged(Pay12Fixture.SHA, "main"))).isInstanceOf(GitHubApiException.class);
        verify(github, times(1)).resolveCommit(LEDGER, "main");
    }

    @Test
    void aMergeOfAnUncheckedCommitIsNotRecordedAndSaysSo() {
        writer.onMerged(merged("bbbbbbb000", "main"));
        verify(github, never()).commitFiles(any(), anyString(), anyString(), anyMap(), anyString());
        verify(github).postPullRequestComment(eq(Pay12Fixture.REPO), eq(11), eq("GateMarshal didn't record this merge in the "
                + "ledger: its last check was for `4d867db`, but `bbbbbbb` was merged."));
        assertThat(audit.recent(null, null, null, 10)).singleElement()
                .extracting(e -> e.getOutcome()).isEqualTo("not recorded");
    }

    @Test
    void mergesIntoOtherBranchesOrWithoutACheckAreNotRecorded() {
        writer.onMerged(merged(Pay12Fixture.SHA, "demo/without-gatemarshal"));
        when(github.getGateMarshalComment(Pay12Fixture.REPO, 11)).thenReturn(Optional.empty());
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        verify(github, never()).commitFiles(any(), anyString(), anyString(), anyMap(), anyString());
        verify(github, never()).postPullRequestComment(any(), anyInt(), anyString());
    }

    @Test
    void aRedeliveredMergeIsRecordedOnce() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> files = ArgumentCaptor.forClass(Map.class);
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        verify(github).commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), files.capture(), anyString());
        when(github.getFileContent(LEDGER, "ledger.json", LEDGER_HEAD)).thenReturn(Optional.of(files.getValue().get("ledger.json")));
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        verify(github, times(1)).commitFiles(any(), anyString(), anyString(), anyMap(), anyString());
    }

    @Test
    void jiraDownStillRecordsTheMerge() {
        when(tracker.findStory("PAY-12")).thenThrow(new IllegalStateException("Jira down"));
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        verify(github).commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), anyMap(), anyString());
    }

    @SuppressWarnings("unchecked")
    @Test
    void aConfirmOfTheMergedPrsRulesIsCommitted() {
        writer.onMerged(merged(Pay12Fixture.SHA, "main"));
        ArgumentCaptor<Map<String, String>> files = ArgumentCaptor.forClass(Map.class);
        verify(github).commitFiles(eq(LEDGER), eq("main"), eq(LEDGER_HEAD), files.capture(), anyString());
        String afterMerge = files.getValue().get("ledger.json");
        when(github.getFileContent(LEDGER, "ledger.json", LEDGER_HEAD)).thenReturn(Optional.of(afterMerge));
        String waiting = afterMerge.contains("\"awaiting_confirmation\"") ? "ok" : "none";
        assertThat(waiting).isEqualTo("ok");

        String reply = writer.reviewRules(Pay12Fixture.REPO, 11, RuleReview.Request.builder()
                .pullRequestUrl("https://github.com/sudharsan-g/payment-service/pull/11").allRules(true).by("sganes14")
                .on(java.time.LocalDate.of(2027, 1, 8)).build());
        assertThat(reply).startsWith("Recorded in the ledger: [PAY-12: ").contains("confirmed by @sganes14](https://github.com/"
                + "sudharsan-g/gatemarshal-ledger/commit/2222222abc)").endsWith("Drift checks now use these rules.");

        String problem = writer.reviewRules(Pay12Fixture.REPO, 11, RuleReview.Request.builder()
                .pullRequestUrl("https://github.com/sudharsan-g/payment-service/pull/11").ruleKey("nope.rule").by("sganes14")
                .on(java.time.LocalDate.of(2027, 1, 8)).build());
        assertThat(problem).startsWith("@sganes14, there is no rule `nope.rule` in the ledger.");
        verify(github, times(2)).commitFiles(any(), anyString(), anyString(), anyMap(), anyString());
    }

    @Test
    void sprintNumbersAreReadFromSprintNames() {
        assertThat(LedgerWriter.sprintNumber("ShopFlow Sprint 8")).isEqualTo(8);
        assertThat(LedgerWriter.sprintNumber("SF Sprint 12 ")).isEqualTo(12);
        assertThat(LedgerWriter.sprintNumber("Backlog")).isNull();
        assertThat(LedgerWriter.sprintNumber(null)).isNull();
    }
}
