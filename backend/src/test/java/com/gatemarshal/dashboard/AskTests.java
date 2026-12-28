package com.gatemarshal.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.claude.ClaudeClient;
import com.gatemarshal.claude.ClaudeCodeDriftChecker;
import com.gatemarshal.dashboard.AskDtos.AskAnswerDto;
import com.gatemarshal.dashboard.AskDtos.AskSourceDto;
import com.gatemarshal.dashboard.AskDtos.CitationDto;

/** Ask the graph (T36) over the seeded ledger. */
class AskTests {

    private static String fixture(String name) {
        try (InputStream in = AskTests.class.getResourceAsStream("/dashboard/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private final Map<String, String> nodes = Map.of("stories/2026/sprint-07/PAY-11.md", fixture("PAY-11.md"));
    private final LedgerView view = new LedgerView(fixture("ledger.json"), p -> Optional.ofNullable(nodes.get(p)));
    private final List<AskSourceDto> sources = view.askSources();

    private List<String> top(String question, int n) {
        return AskRetriever.retrieve(sources, question, n).stream().map(AskSourceDto::getId).toList();
    }

    @Test
    void theLedgerBecomesCitableEntries() {
        assertThat(sources).extracting(AskSourceDto::getKind).contains("story", "rule", "drift", "trends");
        AskSourceDto rule = sources.stream().filter(s -> s.getId().equals("rule:payment.max_attempts")).findFirst().orElseThrow();
        assertThat(rule.getText()).contains("at most 3 times", "History: PAY-4 (sprint 4), superseded");
        AskSourceDto drift = sources.stream().filter(s -> s.getId().equals("drift:PAY-11:0")).findFirst().orElseThrow();
        assertThat(drift.getRef()).isEqualTo("PAY-11");
        assertThat(drift.getText()).contains("Accepted by Vikram Shah (TL)", "Support needs the gateway code");
    }

    @Test
    void retrievalFindsTheRuleTheQuestionIsAbout() {
        assertThat(top("How many times is a failed payment retried?", 3)).contains("rule:payment.max_attempts");
        assertThat(top("Who accepted showing the gateway error code, and why?", 3)).contains("drift:PAY-11:0");
        assertThat(top("What did PAY-9 change?", 1)).containsExactly("story:PAY-9");
        assertThat(top("Refunds under 2,000", 3)).contains("rule:refund.instant_under_2000");
        assertThat(top("zzz qqq", 5)).isEmpty();
    }

    @Test
    void onlyCitationsOfEntriesClaudeWasShownAreKept() {
        List<AskSourceDto> shown = AskRetriever.retrieve(sources, "gateway error code accepted", 5);
        String reply = """
                {"answer": "Vikram Shah accepted it [PAY-11] because support needs the code [PAY-99].",
                 "answered": true, "citations": ["PAY-11", "payment.failure_notice", "made.up"]}
                """;
        AskAnswerDto answer = AskService.fromClaude("q", reply, shown, "test");
        assertThat(answer.getCitations()).extracting(CitationDto::getRef).containsExactly("PAY-11", "payment.failure_notice");
        assertThat(answer.getCitations().get(0).getKind()).isEqualTo("story");
        assertThat(answer.isAnswered()).isTrue();
    }

    @Test
    void withoutClaudeAskListsTheClosestEntries() {
        AskService service = service("samples", mock(ClaudeClient.class), mock(ClaudeCodeDriftChecker.class));
        AskAnswerDto answer = service.ask("How many times is a failed payment retried?");
        assertThat(answer.isAnswered()).isFalse();
        assertThat(answer.getEngine()).isEqualTo("ledger search only");
        assertThat(answer.getNote()).contains("GATEMARSHAL_ASK_ENGINE");
        assertThat(answer.getAnswer()).contains("[payment.max_attempts]");
        assertThat(answer.getCitations()).extracting(CitationDto::getRef).contains("payment.max_attempts");
    }

    @Test
    void claudeCodeAnswersFromTheRetrievedEntries() {
        ClaudeCodeDriftChecker cli = mock(ClaudeCodeDriftChecker.class);
        when(cli.getDescription()).thenReturn("Claude via Claude Code (test)");
        when(cli.ask(anyString(), eq(AskService.SYSTEM), any(), anyString(), eq("medium"))).thenReturn("""
                {"answer": "At most 3 times in total, gateway timeouts included [payment.max_attempts].",
                 "answered": true, "citations": ["payment.max_attempts"]}
                """);
        AskAnswerDto answer = service("claude-code", mock(ClaudeClient.class), cli).ask("  How many times is a failed\n payment retried? ");
        assertThat(answer.getQuestion()).isEqualTo("How many times is a failed payment retried?");
        assertThat(answer.getEngine()).isEqualTo("Claude via Claude Code (test)");
        assertThat(answer.getCitations()).extracting(CitationDto::getRef).containsExactly("payment.max_attempts");
        verify(cli).ask(anyString(), eq(AskService.SYSTEM), any(),
                org.mockito.ArgumentMatchers.contains("<entry ref=\"payment.max_attempts\" kind=\"rule\">"), eq("medium"));
    }

    @Test
    void aClaudeFailureStillGivesTheClosestEntries() {
        ClaudeCodeDriftChecker cli = mock(ClaudeCodeDriftChecker.class);
        when(cli.ask(anyString(), anyString(), any(), anyString(), anyString()))
                .thenThrow(new com.gatemarshal.claude.ClaudeException("timed out"));
        AskAnswerDto answer = service("claude-code", mock(ClaudeClient.class), cli).ask("payment retries");
        assertThat(answer.isAnswered()).isFalse();
        assertThat(answer.getNote()).contains("timed out");
    }

    @Test
    void emptyOrLongQuestionsAreRefused() {
        AskService service = service("samples", mock(ClaudeClient.class), mock(ClaudeCodeDriftChecker.class));
        assertThatThrownBy(() -> service.ask("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.ask("x".repeat(501))).isInstanceOf(IllegalArgumentException.class);
    }

    private AskService service(String engine, ClaudeClient api, ClaudeCodeDriftChecker cli) {
        DashboardService ledger = mock(DashboardService.class);
        when(ledger.view()).thenReturn(view);
        return new AskService(ledger, api, cli, engine, "medium");
    }
}
