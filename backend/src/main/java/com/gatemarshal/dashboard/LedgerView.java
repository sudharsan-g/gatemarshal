package com.gatemarshal.dashboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;

import com.gatemarshal.dashboard.AskDtos.AskSourceDto;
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

    /**
     * The ledger as entries Ask can retrieve and cite (T36): each story, rule and drift, and the
     * trends table. Read from ledger.json only; story text is added later for the stories picked.
     */
    public List<AskSourceDto> askSources() {
        List<AskSourceDto> out = new ArrayList<>();
        for (JsonNode s : index.path("stories")) {
            String key = text(s, "key");
            StringBuilder t = new StringBuilder("Story ").append(key).append(": ").append(text(s, "summary"))
                    .append("\nService: ").append(text(s, "service")).append(". Sprint ").append(sprintOf(s))
                    .append(". Epic: ").append(text(s, "epic")).append(". Jira status: ").append(text(s, "status")).append('.');
            if (s.path("checked_by_gatemarshal").asBoolean(false)) {
                t.append("\nGateMarshal checked its pull request");
                if (s.path("pull_request").path("number").isNumber()) {
                    t.append(" #").append(s.path("pull_request").path("number").asInt());
                }
                t.append("; verdict: ").append(text(s, "verdict")).append('.');
            } else {
                t.append("\nMerged before GateMarshal was installed.");
            }
            appendIf(t, "Resolution", text(s, "resolution"));
            appendIf(t, "Release note", text(s, "release_note"));
            List<String> rules = new ArrayList<>();
            s.path("rules").forEach(r -> rules.add(r.asString()));
            if (!rules.isEmpty()) {
                t.append("\nRules it set or changed: ").append(String.join(", ", rules)).append('.');
            }
            List<DriftDto> drifts = driftsOf(s);
            for (DriftDto d : drifts) {
                t.append("\nDrift (").append(d.getStatus()).append("): ").append(d.getTitle());
            }
            out.add(AskSourceDto.builder().id("story:" + key).kind("story").ref(key).label(key + " " + text(s, "summary"))
                    .service(text(s, "service")).text(t.toString()).build());
            for (int i = 0; i < drifts.size(); i++) {
                DriftDto d = drifts.get(i);
                StringBuilder dt = new StringBuilder("Drift on story ").append(key).append(" (").append(text(s, "summary"))
                        .append("), sprint ").append(d.getSprint()).append(", ").append(d.getService()).append(": ")
                        .append(d.getTitle()).append(".\nType: ").append(d.getType()).append(". Outcome: ")
                        .append(switch (d.getStatus()) {
                            case "fixed" -> "fixed before the merge";
                            case "accepted" -> "accepted";
                            default -> "still open when merged";
                        }).append('.');
                appendIf(dt, "Rule", d.getRuleKey());
                if (d.getBy() != null) {
                    dt.append("\nAccepted by ").append(d.getBy()).append(d.getReason() == null ? "." : ": \"" + d.getReason() + "\"");
                }
                out.add(AskSourceDto.builder().id("drift:" + key + ":" + i).kind("drift").ref(key).label(key + ": " + d.getTitle())
                        .service(d.getService()).text(dt.toString()).build());
            }
        }
        for (JsonNode r : index.path("rules")) {
            String key = text(r, "key");
            List<String> services = new ArrayList<>();
            r.path("services").forEach(x -> services.add(x.asString()));
            StringBuilder t = new StringBuilder("Rule ").append(key).append(": ").append(text(r, "statement"))
                    .append("\nStatus: ").append(text(r, "status")).append(". Services: ").append(String.join(", ", services))
                    .append(". Set by story ").append(text(r, "story_key")).append(". Source: ").append(text(r, "source")).append('.');
            JsonNode code = r.path("code_ref");
            if (code.isObject()) {
                t.append("\nIn the code: ").append(text(code, "file"));
                if (code.path("start_line").isNumber()) {
                    t.append(" line ").append(code.path("start_line").asInt());
                }
                t.append('.');
            }
            for (JsonNode h : r.path("timeline")) {
                JsonNode story = find(index.path("stories"), text(h, "story_key"));
                t.append("\nHistory: ").append(text(h, "story_key"));
                if (story != null) {
                    t.append(" (sprint ").append(sprintOf(story)).append(')');
                }
                t.append(", ").append(text(h, "status")).append(": ").append(text(h, "statement"));
            }
            JsonNode accepted = r.path("accepted_drift");
            if (accepted.isObject()) {
                t.append("\nAccepted drift on ").append(text(accepted, "story_key")).append(": ").append(text(accepted, "what"))
                        .append(" Accepted by ").append(text(accepted, "by")).append(": \"").append(text(accepted, "reason")).append('"');
            }
            if (r.path("confirmed").isObject()) {
                t.append("\nConfirmed by ").append(text(r.path("confirmed"), "by")).append(" on ").append(text(r.path("confirmed"), "on")).append('.');
            }
            if (r.path("dropped").isObject()) {
                t.append("\nDropped by ").append(text(r.path("dropped"), "by")).append(": ").append(text(r.path("dropped"), "reason"));
            }
            out.add(AskSourceDto.builder().id("rule:" + key).kind("rule").ref(key).label(key)
                    .service(services.isEmpty() ? text(r, "service") : services.get(0)).text(t.toString()).build());
        }
        StringBuilder t = new StringBuilder("Trends: drifts GateMarshal caught per service per sprint (checked PRs, drifts, fixed, accepted, open, needed clarification).");
        for (TrendDto row : trends()) {
            t.append("\nSprint ").append(row.getSprint()).append(", ").append(row.getService()).append(": ").append(row.getChecked())
                    .append(" checked, ").append(row.getDrifts()).append(" drifts, ").append(row.getFixed()).append(" fixed, ")
                    .append(row.getAccepted()).append(" accepted, ").append(row.getOpen()).append(" open, ")
                    .append(row.getClarifications()).append(" clarifications");
        }
        t.append("\nGateMarshal was installed in sprint ").append(index.path("baseline").path("sprint").asInt())
                .append("; stories merged before then were not checked.");
        out.add(AskSourceDto.builder().id("trends").kind("trends").ref("trends").label("Trends").text(t.toString()).build());
        return out;
    }

    /** The story's text from its node, for the stories Ask picked. */
    public Optional<String> storyText(String key) {
        JsonNode s = find(index.path("stories"), key);
        return s == null ? Optional.empty() : nodes.apply(text(s, "node")).map(LedgerRenderer::storyTextOf);
    }

    private static void appendIf(StringBuilder t, String label, String value) {
        if (value != null && !value.isBlank()) {
            t.append("\n").append(label).append(": ").append(value);
        }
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
