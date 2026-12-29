package com.gatemarshal.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** eval/cases.json stays consistent with the demo stories. */
class EvalCasesFileTests {

    @Test
    void everyCaseIsComplete() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        JsonNode doc = json.readTree(Files.readString(EvalRunner.defaultCasesFile()));
        Path stories = Files.exists(Path.of("demo", "stories.json")) ? Path.of("demo", "stories.json") : Path.of("..", "demo", "stories.json");
        Set<String> storyKeys = new HashSet<>();
        json.readTree(Files.readString(stories)).path("issues").forEach(i -> storyKeys.add(i.path("key").asString()));
        List<String> mergeOrder = new ArrayList<>();
        doc.path("merge_order").forEach(k -> mergeOrder.add(k.asString()));
        Set<String> ids = new HashSet<>();

        assertThat(doc.path("cases").size()).isGreaterThanOrEqualTo(20);
        for (JsonNode node : doc.path("cases")) {
            EvalCase c = new EvalCase(node);
            assertThat(ids.add(c.getId())).as("unique id %s", c.getId()).isTrue();
            assertThat(c.getBase()).as(c.getId()).matches("[0-9a-f]{40}");
            // A story branch, or a pinned commit for a demo test PR whose branch is deleted afterwards (T43).
            assertThat(c.getHead()).as(c.getId()).matches("story/.+|[0-9a-f]{40}");
            assertThat(storyKeys).as(c.getId()).contains(c.getStory());
            assertThat(c.getExpectedVerdicts()).as(c.getId()).isNotEmpty()
                    .allMatch(v -> Set.of("no_drift", "drift", "needs_clarification", "no_story").contains(v));
            if (c.getLedgerAsOf().startsWith("before ")) {
                assertThat(mergeOrder).as(c.getId()).contains(c.getLedgerAsOf().substring(7));
            } else {
                assertThat(c.getLedgerAsOf()).isEqualTo("end of sprint 7");
            }
            for (DriftExpectation e : c.getExpectedDrifts()) {
                assertThat(e.getRuleKeys().isEmpty() && e.getAllOf().isEmpty()).as(c.getId() + " " + e.getId()).isFalse();
            }
            if (c.getExpectedVerdicts().equals(List.of("drift"))) {
                assertThat(c.getExpectedDrifts()).as(c.getId() + " expects a drift but names none").isNotEmpty();
            }
        }
        assertThat(EvalRunner.notYetMerged(new EvalCase(doc.path("cases").get(0)), mergeOrder))
                .contains("PAY-7", "PAY-11").doesNotContain("CHK-6");
    }
}
