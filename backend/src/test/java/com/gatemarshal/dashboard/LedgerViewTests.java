package com.gatemarshal.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gatemarshal.dashboard.DashboardDtos.DriftDto;
import com.gatemarshal.dashboard.DashboardDtos.GraphNodeDto;
import com.gatemarshal.dashboard.DashboardDtos.TrendDto;

/** The dashboard's view of the seeded ledger: sprints 6-7 with the drifts GateMarshal found. */
class LedgerViewTests {

    private static String fixture(String name) {
        try (InputStream in = LedgerViewTests.class.getResourceAsStream("/dashboard/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private final Map<String, String> nodes = Map.of(
            "rules/payment.max_attempts.md", fixture("payment.max_attempts.md"),
            "stories/2026/sprint-07/PAY-11.md", fixture("PAY-11.md"));
    private final LedgerView view = new LedgerView(fixture("ledger.json"), p -> Optional.ofNullable(nodes.get(p)));

    @Test
    void theOverviewCountsWhatTheLedgerHolds() {
        var o = view.overview("sudharsan-g/gatemarshal-ledger", "main");
        assertThat(o.getBaselineSprint()).isEqualTo(6);
        assertThat(o.getSprints()).containsExactly(1, 2, 3, 4, 5, 6, 7);
        assertThat(o.getServices()).extracting(DashboardDtos.ServiceDto::getName)
                .containsExactly("payment-service", "checkout-service", "refund-service");
        assertThat(o.getStories()).isEqualTo(24);
        assertThat(o.getDrifts()).isEqualTo(4);
        assertThat(o.getDriftsOpen()).isZero();
    }

    @Test
    void driftsCarryWhatHappenedToThem() {
        assertThat(view.drifts()).extracting(DriftDto::getStoryKey, DriftDto::getStatus, DriftDto::getTitle).contains(
                org.assertj.core.groups.Tuple.tuple("PAY-11", "accepted", "Also shows the raw gateway error code"),
                org.assertj.core.groups.Tuple.tuple("CHK-10", "fixed", "2,000 cap not in code"),
                org.assertj.core.groups.Tuple.tuple("PAY-9", "fixed", "Timeouts retried forever"));
        DriftDto accepted = view.drifts().stream().filter(d -> d.getStoryKey().equals("PAY-11")).findFirst().orElseThrow();
        assertThat(accepted.getBy()).isEqualTo("Vikram Shah (TL)");
        assertThat(accepted.getRuleKey()).isEqualTo("payment.failure_notice");
        assertThat(accepted.getType()).isEqualTo("extra");
        assertThat(view.drifts().get(0).getSprint()).isEqualTo(7);
    }

    @Test
    void theGraphLinksServicesStoriesRulesAndDrifts() {
        var g = view.graph();
        assertThat(g.getNodes()).filteredOn(n -> n.getKind().equals("service")).hasSize(3);
        GraphNodeDto drift = g.getNodes().stream().filter(n -> n.getId().equals("drift:PAY-11:1")).findFirst().orElseThrow();
        assertThat(drift.getStatus()).isEqualTo("accepted");
        assertThat(drift.getRef()).isEqualTo("PAY-11");
        assertThat(g.getEdges()).anyMatch(e -> e.getSource().equals("drift:PAY-11:1") && e.getTarget().equals("rule:payment.failure_notice"))
                .anyMatch(e -> e.getSource().equals("story:PAY-9") && e.getTarget().equals("rule:payment.max_attempts"))
                .anyMatch(e -> e.getSource().equals("rule:payment.max_attempts") && e.getTarget().equals("service:payment-service"));
        // Every edge joins two nodes that exist.
        var ids = g.getNodes().stream().map(GraphNodeDto::getId).toList();
        assertThat(g.getEdges()).allMatch(e -> ids.contains(e.getSource()) && ids.contains(e.getTarget()));
    }

    @Test
    void aStoryShowsItsTextDriftsAndRules() {
        var s = view.story("PAY-11").orElseThrow();
        assertThat(s.getStory().getVerdict()).isEqualTo("drift");
        assertThat(s.getStory().getPullRequestNumber()).isEqualTo(9);
        assertThat(s.getStoryText()).startsWith("Owner: Arjun Mehta").contains("The failure notice says why the payment failed");
        assertThat(s.getDrifts()).hasSize(1);
        assertThat(s.getRules()).extracting(DashboardDtos.RuleSummaryDto::getKey).containsExactly("payment.failure_notice");
        assertThat(view.story("NOPE-1")).isEmpty();
    }

    @Test
    void aRuleShowsWhereItLivesAndItsTimeline() {
        var r = view.rule("payment.max_attempts").orElseThrow();
        assertThat(r.getRule().getStatement()).isEqualTo("A failed payment is tried at most 3 times in total, gateway timeouts included.");
        assertThat(r.getCodeFile()).isEqualTo("src/main/java/com/shopflow/payment/PaymentService.java");
        assertThat(r.getCodeStartLine()).isEqualTo(11);
        assertThat(r.getSnippet()).contains("MAX_ATTEMPTS = 3");
        assertThat(r.getTimeline()).extracting(DashboardDtos.TimelineEntryDto::getStoryKey, DashboardDtos.TimelineEntryDto::getSprint,
                DashboardDtos.TimelineEntryDto::getStatus).containsExactly(
                        org.assertj.core.groups.Tuple.tuple("PAY-4", 4, "superseded"),
                        org.assertj.core.groups.Tuple.tuple("PAY-7", 6, "superseded"),
                        org.assertj.core.groups.Tuple.tuple("PAY-9", 6, "current"));
        assertThat(view.rule("payment.failure_notice").orElseThrow().getAcceptedDrift())
                .startsWith("PAY-11: The notice also shows the gateway's error code").contains("Accepted by Vikram Shah (TL)");
    }

    @Test
    void trendsCountPerServicePerSprintFromTheBaseline() {
        var trends = view.trends();
        assertThat(trends).hasSize(6).allMatch(t -> t.getSprint() >= 6);
        TrendDto payments7 = trends.stream().filter(t -> t.getSprint() == 7 && t.getService().equals("payment-service")).findFirst().orElseThrow();
        // Sprint 7 payments: PAY-10 (clarification), PAY-11 (accepted), REF-9 (fixed, a refund story in payment-service).
        assertThat(payments7.getChecked()).isEqualTo(3);
        assertThat(payments7.getDrifts()).isEqualTo(2);
        assertThat(payments7.getFixed()).isEqualTo(1);
        assertThat(payments7.getAccepted()).isEqualTo(1);
        assertThat(payments7.getClarifications()).isEqualTo(1);
    }

    @Test
    void releaseNotesListTheSprintsStories() {
        var notes = view.releaseNotes(7);
        assertThat(notes.getNotes()).extracting(DashboardDtos.ReleaseNoteDto::getStoryKey)
                .containsExactlyInAnyOrder("CHK-10", "CHK-11", "PAY-10", "PAY-11", "REF-8", "REF-9");
        assertThat(view.releaseNotes(99).getNotes()).isEmpty();
    }
}
