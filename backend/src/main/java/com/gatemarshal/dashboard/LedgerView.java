package com.gatemarshal.dashboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;

import com.gatemarshal.dashboard.DashboardDtos.DriftDto;
import com.gatemarshal.dashboard.DashboardDtos.GraphDto;
import com.gatemarshal.dashboard.DashboardDtos.GraphEdgeDto;
import com.gatemarshal.dashboard.DashboardDtos.GraphNodeDto;
import com.gatemarshal.dashboard.DashboardDtos.OverviewDto;
import com.gatemarshal.dashboard.DashboardDtos.ReleaseNoteDto;
import com.gatemarshal.dashboard.DashboardDtos.ReleaseNotesDto;
import com.gatemarshal.dashboard.DashboardDtos.RuleDetailDto;
import com.gatemarshal.dashboard.DashboardDtos.RuleSummaryDto;
import com.gatemarshal.dashboard.DashboardDtos.ServiceDto;
import com.gatemarshal.dashboard.DashboardDtos.StoryDetailDto;
import com.gatemarshal.dashboard.DashboardDtos.StorySummaryDto;
import com.gatemarshal.dashboard.DashboardDtos.TimelineEntryDto;
import com.gatemarshal.dashboard.DashboardDtos.TrendDto;
import com.gatemarshal.ledger.LedgerRenderer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The ledger as the dashboard shows it (T31): built from ledger.json, with story text and code
 * snippets read from the nodes on demand. Pure, so it is tested with ledger fixtures.
 */
public final class LedgerView {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JsonNode index;
    /** Reads a node of the ledger by path, e.g. rules/payment.max_attempts.md. */
    private final Function<String, Optional<String>> nodes;

    public LedgerView(String ledgerJson, Function<String, Optional<String>> nodes) {
        this.index = JSON.readTree(ledgerJson);
        this.nodes = nodes;
    }

    public OverviewDto overview(String ledgerRepo, String branch) {
        List<DriftDto> drifts = drifts();
        OverviewDto.OverviewDtoBuilder out = OverviewDto.builder().ledgerRepo(ledgerRepo).branch(branch)
                .baselineSprint(index.path("baseline").path("sprint").asInt(0))
                .baselineNote(text(index.path("baseline"), "note"))
                .sprints(sprints())
                .stories(index.path("stories").size())
                .rules(count(index.path("rules"), r -> "current".equals(text(r, "status"))))
                .rulesAwaiting(count(index.path("rules"), r -> "awaiting_confirmation".equals(text(r, "status"))))
                .drifts(drifts.size())
                .driftsOpen((int) drifts.stream().filter(d -> "open".equals(d.getStatus())).count());
        for (JsonNode s : index.path("services")) {
            out.service(ServiceDto.builder().name(text(s, "name")).squad(text(s, "squad")).techLead(text(s, "tech_lead"))
                    .summary(text(s, "summary")).rules(s.path("rules").size()).stories(s.path("stories").size()).build());
        }
        return out.build();
    }

    /** Sprints with at least one story, in order. */
    public List<Integer> sprints() {
        TreeSet<Integer> sprints = new TreeSet<>();
        for (JsonNode s : index.path("stories")) {
            if (s.path("sprint").isNumber()) {
                sprints.add(s.path("sprint").asInt());
            }
        }
        return new ArrayList<>(sprints);
    }

    public GraphDto graph() {
        GraphDto.GraphDtoBuilder g = GraphDto.builder();
        for (JsonNode s : index.path("services")) {
            String name = text(s, "name");
            g.node(GraphNodeDto.builder().id("service:" + name).kind("service").label(name).ref(name).service(name).build());
        }
        for (JsonNode r : index.path("rules")) {
            String key = text(r, "key");
            g.node(GraphNodeDto.builder().id("rule:" + key).kind("rule").label(key).ref(key).service(text(r, "service"))
                    .status(text(r, "status")).build());
            for (JsonNode s : r.path("services")) {
                g.edge(GraphEdgeDto.builder().source("rule:" + key).target("service:" + s.asString()).kind("binds").build());
            }
        }
        for (JsonNode s : index.path("stories")) {
            String key = text(s, "key");
            String id = "story:" + key;
            g.node(GraphNodeDto.builder().id(id).kind("story").label(key).ref(key).service(text(s, "service"))
                    .sprint(sprintOf(s)).status(text(s, "verdict")).build());
            g.edge(GraphEdgeDto.builder().source(id).target("service:" + text(s, "service")).kind("in").build());
            for (JsonNode r : s.path("rules")) {
                if (find(index.path("rules"), r.asString()) != null) {
                    g.edge(GraphEdgeDto.builder().source(id).target("rule:" + r.asString()).kind("touches").build());
                }
            }
            int n = 1;
            for (DriftDto d : driftsOf(s)) {
                String driftId = "drift:" + key + ":" + n++;
                g.node(GraphNodeDto.builder().id(driftId).kind("drift").label(d.getTitle()).ref(key).service(d.getService())
                        .sprint(d.getSprint()).status(d.getStatus()).build());
                g.edge(GraphEdgeDto.builder().source(driftId).target(id).kind("found").build());
                if (d.getRuleKey() != null && find(index.path("rules"), d.getRuleKey()) != null) {
                    g.edge(GraphEdgeDto.builder().source(driftId).target("rule:" + d.getRuleKey()).kind("on").build());
                }
            }
        }
        return g.build();
    }

    /** Every drift in the ledger, newest sprint first. */
    public List<DriftDto> drifts() {
        List<DriftDto> all = new ArrayList<>();
        for (JsonNode s : index.path("stories")) {
            all.addAll(driftsOf(s));
        }
        all.sort(Comparator.comparing((DriftDto d) -> d.getSprint() == null ? 0 : d.getSprint()).reversed());
        return all;
    }

    public List<StorySummaryDto> stories() {
        List<StorySummaryDto> out = new ArrayList<>();
        for (JsonNode s : index.path("stories")) {
            out.add(summary(s));
        }
        return out;
    }

    public Optional<StoryDetailDto> story(String key) {
        JsonNode s = find(index.path("stories"), key);
        if (s == null) {
            return Optional.empty();
        }
        StoryDetailDto.StoryDetailDtoBuilder out = StoryDetailDto.builder().story(summary(s))
                .storyText(nodes.apply(text(s, "node")).map(LedgerRenderer::storyTextOf).orElse(null))
                .releaseNote(text(s, "release_note")).mergedCommit(text(s, "merged_commit")).mergedOn(text(s, "merged_on"))
                .checkedCommit(text(s, "checked_commit")).drifts(driftsOf(s));
        for (JsonNode r : s.path("rules")) {
            JsonNode rule = find(index.path("rules"), r.asString());
            if (rule != null) {
                out.rule(ruleSummary(rule));
            }
        }
        return Optional.of(out.build());
    }

    public List<RuleSummaryDto> rules() {
        List<RuleSummaryDto> out = new ArrayList<>();
        for (JsonNode r : index.path("rules")) {
            out.add(ruleSummary(r));
        }
        return out;
    }

    public Optional<RuleDetailDto> rule(String key) {
        JsonNode r = find(index.path("rules"), key);
        if (r == null) {
            return Optional.empty();
        }
        JsonNode code = r.path("code_ref");
        JsonNode accepted = r.path("accepted_drift");
        RuleDetailDto.RuleDetailDtoBuilder out = RuleDetailDto.builder().rule(ruleSummary(r)).source(text(r, "source"))
                .codeFile(text(code, "file")).codeStartLine(code.path("start_line").isNumber() ? code.path("start_line").asInt() : null)
                .codeEndLine(code.path("end_line").isNumber() ? code.path("end_line").asInt() : null).codeUrl(text(code, "url"))
                .snippet(nodes.apply("rules/" + key + ".md").map(LedgerRenderer::snippetOf).orElse(null))
                .acceptedDrift(accepted.isObject()
                        ? text(accepted, "story_key") + ": " + text(accepted, "what") + " Accepted by " + text(accepted, "by")
                                + ": \"" + text(accepted, "reason") + "\""
                        : null)
                .confirmedBy(text(r.path("confirmed"), "by")).confirmedOn(text(r.path("confirmed"), "on"))
                .extractedStatement(text(r, "extracted_statement"))
                .droppedBy(text(r.path("dropped"), "by")).droppedReason(text(r.path("dropped"), "reason"));
        for (JsonNode t : r.path("timeline")) {
            JsonNode story = find(index.path("stories"), text(t, "story_key"));
            out.timelineEntry(TimelineEntryDto.builder().storyKey(text(t, "story_key"))
                    .storySummary(story == null ? null : text(story, "summary")).sprint(story == null ? null : sprintOf(story))
                    .statement(text(t, "statement")).status(text(t, "status")).build());
        }
        return Optional.of(out.build());
    }

    /** Drifts per service per sprint, from the baseline sprint on (before it nothing was checked). */
    public List<TrendDto> trends() {
        Map<String, TrendDto.TrendDtoBuilder> rows = new LinkedHashMap<>();
        Map<String, int[]> counts = new LinkedHashMap<>();
        int baseline = index.path("baseline").path("sprint").asInt(0);
        List<String> services = new ArrayList<>();
        index.path("services").forEach(s -> services.add(text(s, "name")));
        for (int sprint : sprints()) {
            if (sprint < baseline) {
                continue;
            }
            for (String service : services) {
                String k = sprint + "/" + service;
                rows.put(k, TrendDto.builder().sprint(sprint).service(service));
                counts.put(k, new int[6]);
            }
        }
        for (JsonNode s : index.path("stories")) {
            int[] c = counts.get(sprintOf(s) + "/" + text(s, "service"));
            if (c == null || !s.path("checked_by_gatemarshal").asBoolean(false)) {
                continue;
            }
            c[0]++;
            for (DriftDto d : driftsOf(s)) {
                c[1]++;
                c["fixed".equals(d.getStatus()) ? 2 : "accepted".equals(d.getStatus()) ? 3 : 4]++;
            }
            if ("needs_clarification".equals(text(s, "verdict"))) {
                c[5]++;
            }
        }
        List<TrendDto> out = new ArrayList<>();
        rows.forEach((k, b) -> {
            int[] c = counts.get(k);
            out.add(b.checked(c[0]).drifts(c[1]).fixed(c[2]).accepted(c[3]).open(c[4]).clarifications(c[5]).build());
        });
        return out;
    }

    public ReleaseNotesDto releaseNotes(int sprint) {
        ReleaseNotesDto.ReleaseNotesDtoBuilder out = ReleaseNotesDto.builder().sprint(sprint);
        for (JsonNode s : index.path("stories")) {
            Integer storySprint = sprintOf(s);
            if (storySprint == null || storySprint != sprint) {
                continue;
            }
            out.note(ReleaseNoteDto.builder().storyKey(text(s, "key")).summary(text(s, "summary")).service(text(s, "service"))
                    .note(text(s, "release_note")).resolution(text(s, "resolution"))
                    .openDrifts(s.path("open_drifts").size()).acceptedDrifts(s.path("accepted_drifts").size())
                    .pullRequestUrl(text(s.path("pull_request"), "url")).build());
        }
        return out.build();
    }

    private List<DriftDto> driftsOf(JsonNode s) {
        List<DriftDto> out = new ArrayList<>();
        DriftDto base = DriftDto.builder().storyKey(text(s, "key")).storySummary(text(s, "summary")).service(text(s, "service"))
                .sprint(sprintOf(s)).pullRequestUrl(text(s.path("pull_request"), "url")).build();
        for (JsonNode f : s.path("fixed_drifts")) {
            out.add(base.toBuilder().title(f.asString()).status("fixed").build());
        }
        for (JsonNode a : s.path("accepted_drifts")) {
            out.add(base.toBuilder().title(text(a, "title")).type(text(a, "type")).status("accepted").ruleKey(text(a, "rule_key"))
                    .by(text(a, "by")).reason(text(a, "reason")).build());
        }
        for (JsonNode o : s.path("open_drifts")) {
            out.add(base.toBuilder().title(o.asString()).status("open").build());
        }
        return out;
    }

    private StorySummaryDto summary(JsonNode s) {
        JsonNode pr = s.path("pull_request");
        return StorySummaryDto.builder().key(text(s, "key")).summary(text(s, "summary")).service(text(s, "service"))
                .sprint(sprintOf(s)).epic(text(s, "epic")).status(text(s, "status")).resolution(text(s, "resolution"))
                .checked(s.path("checked_by_gatemarshal").asBoolean(false)).verdict(text(s, "verdict"))
                .drifts(driftsOf(s).size()).pullRequestUrl(text(pr, "url"))
                .pullRequestNumber(pr.path("number").isNumber() ? pr.path("number").asInt() : null).build();
    }

    private static RuleSummaryDto ruleSummary(JsonNode r) {
        RuleSummaryDto.RuleSummaryDtoBuilder out = RuleSummaryDto.builder().key(text(r, "key")).statement(text(r, "statement"))
                .status(text(r, "status")).storyKey(text(r, "story_key")).acceptedDrift(r.path("accepted_drift").isObject());
        r.path("services").forEach(s -> out.service(s.asString()));
        return out.build();
    }

    private static Integer sprintOf(JsonNode s) {
        return s.path("sprint").isNumber() ? s.path("sprint").asInt() : null;
    }

    private static int count(JsonNode array, java.util.function.Predicate<JsonNode> test) {
        int n = 0;
        for (JsonNode x : array) {
            if (test.test(x)) {
                n++;
            }
        }
        return n;
    }

    private static JsonNode find(JsonNode array, String key) {
        for (JsonNode x : array) {
            if (key != null && key.equals(text(x, "key"))) {
                return x;
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
