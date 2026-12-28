package com.gatemarshal.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.context.ContextBuilder;
import com.gatemarshal.context.LedgerClient;
import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftChecker;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.TrackerClient;

class EvalRunnerTests {

    static final String CONTROLLER = """
            package com.shopflow.payment;

            @RestController
            @RequestMapping("/payments")
            public class PaymentController {

                @PostMapping
                public PaymentResult pay(@RequestBody Order order) {
                    return PaymentResult.of(order, payments.pay(order));
                }
            }
            """;

    @Test
    void runsACaseWithTheLedgerAsItWasAndWritesTheReport(@TempDir Path dir) throws Exception {
        String ledgerJson = Files.readString(Path.of(getClass().getResource("/eval/ledger.json").toURI()));
        Path cases = dir.resolve("cases.json");
        Files.writeString(cases, """
                {"owner":"sudharsan-g","merge_order":["CHK-6","CHK-7","REF-5","REF-6","CHK-9","PAY-7","PAY-8","PAY-9","CHK-10","REF-8","CHK-11","REF-9","PAY-10","PAY-11"],"cases":[
                 {"id":"PAY-12","repo":"payment-service","base":"c57a6ee","head":"story/payment-confirmation-details","story":"PAY-12",
                  "ledger_as_of":"end of sprint 7","expect":{"verdicts":["drift"],
                  "drifts":[{"id":"contract-break","rule_keys":["contract.post_payments_returns_status"],"all_of":[]}],"allowed":[]}},
                 {"id":"PAY-9","repo":"payment-service","base":"fe39099","head":"story/payment-gateway-backoff","story":"PAY-9",
                  "ledger_as_of":"before PAY-9","expect":{"verdicts":["drift"],
                  "drifts":[{"id":"timeouts","rule_keys":[],"all_of":["timeout"]}],"allowed":[]}}]}""");

        GitHubClient github = mock(GitHubClient.class);
        when(github.getRepoInstallationId("sudharsan-g", "payment-service")).thenReturn(42L);
        when(github.resolveCommit(any(), anyString())).thenReturn("4d867dbef0335d241ee8030ee88e91b3d6f4b0f4");
        String file = "src/main/java/com/shopflow/payment/PaymentController.java";
        when(github.compareFiles(any(), anyString(), anyString())).thenReturn(List.of(PullRequestFileDto.builder()
                .filename(file).status("modified").patch("@@ -7,3 +7,3 @@\n-    public PaymentStatus pay(\n+    public PaymentResult pay(").build()));
        when(github.getFileContent(any(), eq(file), anyString())).thenReturn(Optional.of(CONTROLLER));
        when(github.getFileContent(any(), eq("ledger.json"), eq("main"))).thenReturn(Optional.of(ledgerJson));
        TrackerClient tracker = mock(TrackerClient.class);
        when(tracker.isConfigured()).thenReturn(true);
        when(tracker.findStory(anyString())).thenAnswer(i -> Optional.of(StoryDto.builder().key(i.getArgument(0))
                .summary("Show payment details").description("The confirmation page shows the transaction ID.").build()));
        DriftChecker claude = mock(DriftChecker.class);
        when(claude.getDescription()).thenReturn("stand-in");
        when(claude.check(any())).thenReturn(Optional.of(DriftResult.parse("""
                {"verdict":"drift","summary":"Breaks checkout.","story":{"key":"PAY-12","title":"t"},
                 "vague_story":{"is_vague":false,"reason":null,"questions":[]},"rules":[],"matches":[],
                 "drifts":[{"type":"extra","rule_key":"contract.post_payments_returns_status","title":"Response shape changed",
                   "story_quote":null,"code_ref":{"file":"%s","line_start":8,"line_end":8,
                   "snippet":"public PaymentResult pay(@RequestBody Order order) {"},"explanation":"x","confidence":"high"}],
                 "release_note":"r"}""".formatted(file))));
        LedgerClient ledger = new LedgerClient(github, "sudharsan-g/gatemarshal-ledger", "main");
        EvalRunner runner = new EvalRunner(github, tracker, ledger, new ContextBuilder(github, ledger, 120000, 200000, 40000, 40, 40000), claude);

        EvalRunDto run = runner.run(cases, Set.of());

        ArgumentCaptor<DriftCheckRequestDto> sent = ArgumentCaptor.forClass(DriftCheckRequestDto.class);
        org.mockito.Mockito.verify(claude, org.mockito.Mockito.times(2)).check(sent.capture());
        assertThat(sent.getAllValues().get(0).getLedgerRules()).contains("contract.post_payments_returns_status");
        // Before PAY-9 the retry rule is PAY-7's (no word on timeouts), and rules of later stories do not exist yet.
        assertThat(sent.getAllValues().get(1).getLedgerRules())
                .contains("\"statement\" : \"A failed payment is tried at most 3 times in total.\"")
                .contains("A card that is not verified is never charged; until it is, the payment is VERIFICATION_REQUIRED.\"")
                .doesNotContain("contract.post_payments_returns_status").doesNotContain("timeout");
        assertThat(sent.getAllValues().get(1).getTitle()).isEqualTo("PAY-9: Show payment details");

        assertThat(run.getScores()).extracting(CaseScoreDto::getCaseId).containsExactly("PAY-12", "PAY-9");
        assertThat(run.getScores().get(0).isPassed()).isTrue();
        assertThat(run.getScores().get(1).getMissed()).containsExactly("timeouts");
        assertThat(run.getScores().get(1).getFalseAlarms()).containsExactly("Response shape changed");
        assertThat(run.getSummary()).startsWith("1/2 cases passed · verdicts 2/2 · drifts caught 1/2 · false alarms 1");

        try (var reports = Files.list(dir.resolve("results"))) {
            List<Path> written = reports.toList();
            assertThat(written).hasSize(2);
            String md = Files.readString(written.stream().filter(p -> p.toString().endsWith(".md")).findFirst().orElseThrow());
            assertThat(md).contains("| PAY-12 | ✅ pass | drift |").contains("- Missed: timeouts")
                    .contains("- False alarm: Response shape changed");
        }
    }

    @Test
    void onlyTheNamedCasesRunAndErrorsDoNotStopTheRest(@TempDir Path dir) throws Exception {
        Path cases = dir.resolve("cases.json");
        Files.writeString(cases, """
                {"owner":"o","merge_order":[],"cases":[
                 {"id":"A","repo":"r","base":"b","head":"story/a","story":"PAY-1","ledger_as_of":"end of sprint 7","expect":{"verdicts":["no_drift"],"drifts":[],"allowed":[]}},
                 {"id":"B","repo":"r","base":"b","head":"story/b","story":"PAY-2","ledger_as_of":"end of sprint 7","expect":{"verdicts":["no_drift"],"drifts":[],"allowed":[]}},
                 {"id":"C","repo":"r","base":"b","head":"story/c","story":"PAY-3","ledger_as_of":"end of sprint 7","expect":{"verdicts":["no_drift"],"drifts":[],"allowed":[]}}]}""");
        GitHubClient github = mock(GitHubClient.class);
        when(github.getRepoInstallationId(any(), any())).thenThrow(new IllegalStateException("App not installed on r"));
        DriftChecker claude = mock(DriftChecker.class);
        when(claude.getDescription()).thenReturn("stand-in");
        EvalRunner runner = new EvalRunner(github, mock(TrackerClient.class), mock(LedgerClient.class), mock(ContextBuilder.class), claude);

        EvalRunDto run = runner.run(cases, Set.of("A", "C"));

        assertThat(run.getScores()).extracting(CaseScoreDto::getCaseId).containsExactly("A", "C");
        assertThat(run.getScores()).allSatisfy(s -> assertThat(s.getError()).isEqualTo("IllegalStateException: App not installed on r"));
        assertThat(run.getSummary()).endsWith("errors 2");
    }
}
