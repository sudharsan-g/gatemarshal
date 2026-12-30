package com.gatemarshal.baseline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.approval.ReviewerConfig;
import com.gatemarshal.approval.ReviewerConfigLoader;
import com.gatemarshal.audit.AuditLog;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.ledger.BaselineUpdate;
import com.gatemarshal.ledger.LedgerChangeDto;
import com.gatemarshal.ledger.LedgerWriter;
import com.gatemarshal.ledger.RuleReview;

class BaselineServiceTests {

    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String ISSUE = "https://github.com/sudharsan-g/inventory-service/issues/4";
    private static final String EMPTY = "{\"version\": 1, \"baseline\": {}, \"services\": [], \"stories\": [], \"rules\": []}";
    private final RepoRefDto repo = RepoRefDto.builder().owner("sudharsan-g").name("inventory-service").installationId(9).build();

    private GitHubClient github;
    private BaselineReader reader;
    private LedgerWriter ledger;
    private ReviewerConfigLoader reviewers;
    private BaselineService service;

    @BeforeEach
    void setUp() {
        github = mock(GitHubClient.class);
        reader = mock(BaselineReader.class);
        ledger = mock(LedgerWriter.class);
        reviewers = mock(ReviewerConfigLoader.class);
        service = new BaselineService(github, reader, ledger, reviewers, mock(AuditLog.class),
                Clock.fixed(Instant.parse("2027-01-12T09:00:00Z"), ZoneOffset.UTC), true);
        when(github.getDefaultBranch(repo)).thenReturn("main");
        when(github.resolveCommit(repo, "main")).thenReturn(SHA);
        when(github.getIssueUrl(repo, 4)).thenReturn(ISSUE);
        when(reviewers.load(repo, "main")).thenReturn(ReviewerConfig.builder().reviewer("meera").build());
        when(ledger.isConfigured()).thenReturn(true);
        when(ledger.readIndex(repo)).thenReturn(EMPTY);
        when(reader.read(eq(repo), eq(SHA), anyMap(), anySet())).thenReturn(BaselineDto.builder().service("inventory-service")
                .commit(SHA).repoUrl("https://github.com/sudharsan-g/inventory-service").summary("Keeps stock counts.").filesRead(3)
                .rule(BaselineRuleDto.builder().key("inventory.low_stock").statement("Stock of 5 or fewer | is low.")
                        .service("inventory-service").service("checkout-service")
                        .file("src/main/java/a/StockService.java").startLine(4).endLine(6).quote("q").build())
                .dropped("inventory.made_up: the quote is not in src/main/java/a/StockService.java").build());
        when(ledger.recordBaseline(eq(repo), any())).thenReturn(LedgerWriter.BaselineRecorded.builder()
                .url("https://github.com/sudharsan-g/gatemarshal-ledger/commit/abc")
                .message("inventory-service: baseline read from 0123456, 1 rule awaiting confirmation")
                .outcome(BaselineUpdate.Outcome.builder().change(LedgerChangeDto.builder().message("m").build()).build()).build());
    }

    private PullRequestCommentEventDto comment(String body, String who) {
        return PullRequestCommentEventDto.builder().repo(repo).pullRequestNumber(4).body(body)
                .commenter(ActorDto.builder().login(who).type("User").build()).build();
    }

    @Test
    void installingOnAServiceOpensTheBaselineIssueAndRecordsTheRules() {
        when(github.getFileContent(repo, ".gatemarshal.yml", "main")).thenReturn(Optional.of("reviewers:\n  - meera\n"));
        when(github.createIssue(eq(repo), anyString(), anyString()))
                .thenReturn(IssueCommentDto.builder().id(4).htmlUrl(ISSUE).build());

        service.onRepositoriesInstalled(List.of(repo));

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(github).createIssue(eq(repo), eq("GateMarshal baseline: confirm inventory-service's business rules"), body.capture());
        assertThat(body.getValue())
                .contains("GateMarshal read **inventory-service**'s code on `main` at `0123456` (3 files) with Claude, and found 1 business rule.")
                .contains("| `inventory.low_stock` | Stock of 5 or fewer \\| is low. *(binds checkout-service)* | "
                        + "[StockService.java 4-6](https://github.com/sudharsan-g/inventory-service/blob/" + SHA
                        + "/src/main/java/a/StockService.java#L4-L6) |")
                .contains("Reviewers (@meera), decide each rule here:").contains("`/gatemarshal confirm all`")
                .contains("Left out: 1 rules Claude gave that did not match the code");
        ArgumentCaptor<BaselineUpdate.Input> input = ArgumentCaptor.forClass(BaselineUpdate.Input.class);
        verify(ledger).recordBaseline(eq(repo), input.capture());
        assertThat(input.getValue().getIssueUrl()).isEqualTo(ISSUE);
        assertThat(input.getValue().getTechLeads()).containsExactly("@meera");
        assertThat(input.getValue().getOn()).hasToString("2027-01-12");
        verify(github).postPullRequestComment(repo, 4, "Recorded in the ledger: [inventory-service: baseline read from 0123456, "
                + "1 rule awaiting confirmation](https://github.com/sudharsan-g/gatemarshal-ledger/commit/abc)");
    }

    @Test
    void aRepoWithoutGateMarshalConfigIsNotReadAsAService() {
        when(github.getFileContent(repo, ".gatemarshal.yml", "main")).thenReturn(Optional.empty());

        service.onRepositoriesInstalled(List.of(repo));

        verify(reader, never()).read(any(), any(), anyMap(), anySet());
        verify(github, never()).createIssue(any(), any(), any());
    }

    @Test
    void aReviewerCanReadTheBaselineAgainOnAnIssue() {
        service.onIssueCommand(comment("/gatemarshal baseline", "meera"));

        verify(github).postPullRequestComment(repo, 4, "@meera, reading inventory-service's code on `main` at `0123456` with Claude. "
                + "This takes a minute or two.");
        verify(github, never()).createIssue(any(), any(), any());
        ArgumentCaptor<BaselineUpdate.Input> input = ArgumentCaptor.forClass(BaselineUpdate.Input.class);
        verify(ledger).recordBaseline(eq(repo), input.capture());
        assertThat(input.getValue().getIssueUrl()).isEqualTo(ISSUE);
    }

    @Test
    void aServiceAlreadyInTheLedgerIsNotReadAgain() {
        when(ledger.readIndex(repo)).thenReturn("{\"services\":[{\"name\":\"inventory-service\"}],\"stories\":[],\"rules\":[]}");

        service.onIssueCommand(comment("/gatemarshal baseline", "meera"));

        verify(github).postPullRequestComment(eq(repo), eq(4), org.mockito.ArgumentMatchers.startsWith(
                "@meera, the baseline was not read: inventory-service is already in the ledger"));
        verify(reader, never()).read(any(), any(), anyMap(), anySet());
    }

    @Test
    void onlyReviewersDecideTheBaseline() {
        service.onIssueCommand(comment("/gatemarshal confirm all", "dev"));

        verify(github).postPullRequestComment(repo, 4, "@dev, only the reviewers in `.gatemarshal.yml` can decide the baseline: @meera.");
        verify(ledger, never()).reviewRules(any(), anyInt(), any());
    }

    @Test
    void confirmingTheLastRuleClosesTheIssue() {
        when(ledger.reviewRules(eq(repo), eq(4), any())).thenReturn("Recorded in the ledger: [x](y)\n\nDrift checks now use these rules.");

        service.onIssueCommand(comment("/gatemarshal confirm all", "meera"));

        ArgumentCaptor<RuleReview.Request> request = ArgumentCaptor.forClass(RuleReview.Request.class);
        verify(ledger).reviewRules(eq(repo), eq(4), request.capture());
        assertThat(request.getValue().getPullRequestUrl()).isEqualTo(ISSUE);
        assertThat(request.getValue().isAllRules()).isTrue();
        assertThat(request.getValue().getBy()).isEqualTo("meera");
        verify(github).closeIssue(repo, 4);
    }

    @Test
    void anAcceptOnAnIssueIsExplained() {
        service.onIssueCommand(comment("/gatemarshal accept 1 fine", "meera"));

        verify(github).postPullRequestComment(eq(repo), eq(4),
                org.mockito.ArgumentMatchers.startsWith("@meera, drifts are accepted on PRs, not issues."));
    }
}
