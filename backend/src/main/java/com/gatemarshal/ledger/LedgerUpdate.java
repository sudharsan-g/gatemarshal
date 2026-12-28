package com.gatemarshal.ledger;

import static com.gatemarshal.ledger.LedgerRenderer.find;
import static com.gatemarshal.ledger.LedgerRenderer.text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Records one merged PR in the ledger (T26): the rules as the merged code implements them, the
 * story with its drift check (fixed, accepted and open drifts), and the service. Works on
 * ledger.json as a tree so fields it doesn't know (e.g. ones the dashboard adds) are kept.
 * Pure: it only reads what it is given, so it is tested without GitHub.
 */
public final class LedgerUpdate {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String RULE_KEY = "[a-z0-9_]+(\\.[a-z0-9_]+)+";

    private LedgerUpdate() {
    }

    /**
     * @param ledgerJson the current ledger.json
     * @param currentFile reads a file of the ledger as it is now (for code snippets kept from before)
     */
    public static LedgerChangeDto apply(String ledgerJson, MergeFactsDto f, Function<String, Optional<String>> currentFile) {
        ObjectNode index = (ObjectNode) JSON.readTree(ledgerJson);
        DriftCheckState state = f.getState();
        DriftResult result = state.getResult();
        String key = state.getStoryKey();
        ArrayNode stories = array(index, "stories");
        ArrayNode rules = array(index, "rules");
        ArrayNode services = array(index, "services");

        ObjectNode previous = (ObjectNode) find(stories, key);
        if (previous != null && f.getMergeCommitSha().equals(text(previous, "merged_commit"))) {
            return LedgerChangeDto.builder().alreadyRecorded(true).message("").build();
        }

        // Rules: the code after the merge is what production follows, so the ledger follows it.
        // T27: a rule Claude named anew but the ledger already has keeps the ledger's key.
        Map<String, String> aliases = RuleMatcher.aliases(result.getRules(), rules, f.getService());
        Map<String, String> snippets = new LinkedHashMap<>();
        Set<String> storyRules = new LinkedHashSet<>();
        List<String> awaiting = new ArrayList<>();
        List<String> confirmed = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        List<String> unverified = new ArrayList<>();
        for (DriftResult.Rule r : result.getRules()) {
            String ruleKey = r.getKey() == null ? null : aliases.getOrDefault(r.getKey(), r.getKey());
            if (ruleKey == null || !ruleKey.matches(RULE_KEY) || r.getStatus() == null) {
                continue;
            }
            if (r.getUnverifiedReason() != null) {
                unverified.add(ruleKey);
                continue;
            }
            ObjectNode rule = (ObjectNode) find(rules, ruleKey);
            switch (r.getStatus()) {
                case DriftResult.Rule.ADDED, DriftResult.Rule.CHANGED -> {
                    DriftCheckState.RuleDecision decision = state.decisionOf(r.getKey()).orElse(null);
                    boolean fresh = rule == null || RuleMatcher.AWAITING.equals(text(rule, "status"));
                    if (fresh && rule == null) {
                        rule = rules.addObject();
                        rule.put("key", ruleKey).put("statement", r.getStatement()).put("service", f.getService());
                        rule.putArray("services").add(f.getService());
                        rule.put("story_key", key).put("source", "merged_pr");
                        rule.putArray("timeline");
                    }
                    if (fresh && decision == null) {
                        // New to the ledger and not decided before the merge: it waits for the tech lead (T27, T30).
                        timeline(rule, key, r.getStatement(), RuleMatcher.AWAITING);
                        rule.put("statement", r.getStatement()).put("story_key", key).put("status", RuleMatcher.AWAITING);
                        awaiting.add(ruleKey);
                    } else if (fresh) {
                        // Confirmed or dropped by a reviewer before the merge (T30).
                        String statement = decision.getStatement() == null ? r.getStatement() : decision.getStatement();
                        String status = decision.isDropped() ? RuleReview.DROPPED : "current";
                        timeline(rule, key, statement, status);
                        rule.put("statement", statement).put("story_key", key).put("status", status);
                        if (decision.getStatement() != null) {
                            rule.put("extracted_statement", r.getStatement());
                        }
                        ObjectNode by = rule.putObject(decision.isDropped() ? "dropped" : "confirmed")
                                .put("by", "@" + decision.getBy()).put("on", decision.getAt().substring(0, 10));
                        if (decision.isDropped()) {
                            by.put("reason", decision.getReason());
                        }
                        (decision.isDropped() ? dropped : confirmed).add(ruleKey);
                    } else if (!same(r.getStatement(), text(rule, "statement")) || !"current".equals(text(rule, "status"))) {
                        timeline(rule, key, r.getStatement(), "current");
                        rule.put("statement", r.getStatement()).put("story_key", key).put("status", "current")
                                .put("source", "merged_pr");
                    }
                    codeRef(rule, f, r.getCodeRef());
                }
                case DriftResult.Rule.UNCHANGED -> {
                    if (rule == null) {
                        continue;
                    }
                    codeRef(rule, f, r.getCodeRef());
                }
                case DriftResult.Rule.REMOVED -> {
                    if (rule == null || !("current".equals(text(rule, "status"))
                            || RuleMatcher.AWAITING.equals(text(rule, "status")))) {
                        continue;
                    }
                    timeline(rule, key, text(rule, "statement"), "removed");
                    rule.put("story_key", key).put("status", "removed");
                }
                default -> {
                    continue;
                }
            }
            storyRules.add(ruleKey);
            if (r.getCodeRef() != null && r.getCodeRef().getSnippet() != null) {
                snippets.put(ruleKey, r.getCodeRef().getSnippet());
            }
        }

        // Drifts: what was fixed before the merge, what reviewers accepted, what was still open.
        List<ObjectNode> accepted = new ArrayList<>();
        Set<String> acceptedRules = new LinkedHashSet<>();
        for (DriftCheckState.Acceptance a : state.getAcceptances()) {
            if (a.getDrift() < 1 || a.getDrift() > state.getDrifts().size()) {
                continue;
            }
            DriftResult.Drift drift = state.getDrifts().get(a.getDrift() - 1);
            ObjectNode entry = JSON.createObjectNode().put("title", drift.getTitle()).put("type", drift.getType())
                    .put("rule_key", drift.getRuleKey()).put("by", "@" + a.getBy()).put("reason", a.getReason())
                    .put("at", a.getAt()).put("commit", a.getCommit());
            accepted.add(entry);
            String driftRule = drift.getRuleKey() == null ? null : aliases.getOrDefault(drift.getRuleKey(), drift.getRuleKey());
            entry.put("rule_key", driftRule);
            ObjectNode rule = driftRule == null ? null : (ObjectNode) find(rules, driftRule);
            if (rule != null) {
                rule.set("accepted_drift", JSON.createObjectNode().put("story_key", key)
                        .put("what", sentence(drift.getTitle())).put("by", "@" + a.getBy()).put("reason", a.getReason()));
                acceptedRules.add(driftRule);
            }
        }
        List<String> open = DriftResult.DRIFT.equals(result.getVerdict())
                ? state.openDrifts().stream().map(n -> state.getDrifts().get(n - 1).getTitle()).toList()
                : List.of();

        // Story
        Integer sprint = f.getSprint() != null ? f.getSprint()
                : previous != null && previous.path("sprint").isNumber() ? Integer.valueOf(previous.path("sprint").asInt()) : null;
        ObjectNode story = JSON.createObjectNode();
        story.put("key", key);
        story.put("summary", firstNonNull(f.getStorySummary(), previous == null ? null : text(previous, "summary"),
                result.getStoryTitle()));
        story.put("service", f.getService());
        if (sprint == null) {
            story.putNull("sprint");
        } else {
            story.put("sprint", sprint.intValue());
        }
        story.put("epic", firstNonNull(f.getEpicKey(), previous == null ? null : text(previous, "epic")));
        story.put("status", "Done");
        story.put("resolution", resolution(state, accepted, open));
        story.put("checked_by_gatemarshal", true);
        story.putObject("pull_request").put("number", f.getPullRequestNumber()).put("url", f.getPullRequestUrl());
        ArrayNode storyRuleList = story.putArray("rules");
        storyRules.forEach(storyRuleList::add);
        String node = previous != null && text(previous, "node") != null ? text(previous, "node")
                : "stories/" + f.getMergedOn().getYear() + "/" + (sprint == null ? "no-sprint" : String.format("sprint-%02d", sprint))
                        + "/" + key + ".md";
        story.put("node", node);
        story.put("verdict", result.getVerdict());
        story.put("checked_commit", state.getHeadSha());
        story.put("merged_commit", f.getMergeCommitSha());
        story.put("merged_on", f.getMergedOn().toString());
        ArrayNode fixedList = story.putArray("fixed_drifts");
        state.getFixedDrifts().forEach(fixedList::add);
        story.putArray("accepted_drifts").addAll(accepted);
        ArrayNode openList = story.putArray("open_drifts");
        open.forEach(openList::add);
        story.put("release_note", result.getReleaseNote());
        replaceOrAdd(stories, previous, story);
        sortStories(stories);

        // Service
        ObjectNode service = (ObjectNode) findBy(services, "name", f.getService());
        if (service == null) {
            service = services.addObject().put("name", f.getService()).put("squad", (String) null)
                    .put("tech_lead", (String) null).put("summary", "");
        }
        service.put("head", f.getMergeCommitSha());
        ArrayNode serviceRules = service.putArray("rules");
        for (JsonNode rule : rules) {
            boolean binds = false;
            for (JsonNode s : rule.path("services")) {
                binds |= s.asString().equals(f.getService());
            }
            if (binds && "current".equals(text(rule, "status"))) {
                serviceRules.add(text(rule, "key"));
            }
        }
        ArrayNode serviceStories = service.putArray("stories");
        for (JsonNode s : stories) {
            if (f.getService().equals(text(s, "service"))) {
                serviceStories.add(text(s, "key"));
            }
        }
        if (!service.has("node")) {
            service.put("node", "services/" + f.getService() + ".md");
        }

        // Files
        LedgerChangeDto.LedgerChangeDtoBuilder change = LedgerChangeDto.builder();
        change.file(node, LedgerRenderer.story(index, story, f.getStoryDescription()));
        change.awaitingRules(awaiting).unverifiedRules(unverified).confirmedRules(confirmed).droppedRules(dropped);
        Set<String> touched = new LinkedHashSet<>(storyRules);
        touched.addAll(acceptedRules);
        for (String ruleKey : touched) {
            JsonNode rule = find(rules, ruleKey);
            String path = "rules/" + ruleKey + ".md";
            String snippet = snippets.containsKey(ruleKey) ? snippets.get(ruleKey)
                    : LedgerRenderer.snippetOf(currentFile.apply(path).orElse(null));
            change.file(path, LedgerRenderer.rule(index, rule, snippet));
        }
        // Every service a touched rule binds lists it, so their nodes change too.
        Set<String> serviceNames = new LinkedHashSet<>();
        serviceNames.add(f.getService());
        for (String ruleKey : touched) {
            for (JsonNode s : find(rules, ruleKey).path("services")) {
                serviceNames.add(s.asString());
            }
        }
        for (String name : serviceNames) {
            JsonNode s = findBy(services, "name", name);
            if (s != null) {
                if (!name.equals(f.getService())) {
                    refreshRules((ObjectNode) s, rules);
                }
                change.file(text(s, "node"), LedgerRenderer.service(index, s));
            }
        }
        change.file("ledger.json", PythonJson.write(index));
        return change.message(key + ": merged PR #" + f.getPullRequestNumber() + " (" + counts(state, accepted, open) + ")")
                .build();
    }

    static void refreshRules(ObjectNode service, ArrayNode rules) {
        String name = text(service, "name");
        ArrayNode list = service.putArray("rules");
        for (JsonNode rule : rules) {
            boolean binds = false;
            for (JsonNode s : rule.path("services")) {
                binds |= s.asString().equals(name);
            }
            if (binds && "current".equals(text(rule, "status"))) {
                list.add(text(rule, "key"));
            }
        }
    }

    /** "1 drift fixed, 1 accepted", "no drift", "1 open at merge". */
    static String counts(DriftCheckState state, List<ObjectNode> accepted, List<String> open) {
        List<String> parts = new ArrayList<>();
        int fixed = state.getFixedDrifts().size();
        if (fixed > 0) {
            parts.add(fixed + (fixed == 1 ? " drift fixed" : " drifts fixed"));
        }
        if (!accepted.isEmpty()) {
            parts.add(parts.isEmpty() ? accepted.size() + (accepted.size() == 1 ? " drift accepted" : " drifts accepted")
                    : accepted.size() + " accepted");
        }
        if (!open.isEmpty()) {
            parts.add(parts.isEmpty() ? open.size() + (open.size() == 1 ? " drift open at merge" : " drifts open at merge")
                    : open.size() + " open at merge");
        }
        if (parts.isEmpty()) {
            String verdict = state.getResult().getVerdict();
            return DriftResult.DRIFT.equals(verdict) || DriftResult.NO_DRIFT.equals(verdict) || verdict == null
                    ? "no drift" : verdict.replace('_', ' ');
        }
        return String.join(", ", parts);
    }

    private static String resolution(DriftCheckState state, List<ObjectNode> accepted, List<String> open) {
        String counts = counts(state, accepted, open);
        String by = accepted.stream().map(a -> text(a, "by")).distinct().collect(Collectors.joining(", "));
        return "Merged; " + counts + (by.isEmpty() ? "" : " (accepted by " + by + ")") + "; recorded by GateMarshal";
    }

    /** Ends the rule's current timeline entry and adds one for this story (or replaces this story's entry). */
    private static void timeline(ObjectNode rule, String storyKey, String statement, String status) {
        ArrayNode timeline = array(rule, "timeline");
        for (int i = timeline.size() - 1; i >= 0; i--) {
            if (storyKey.equals(text(timeline.get(i), "story_key"))) {
                timeline.remove(i);
            }
        }
        for (JsonNode t : timeline) {
            if ("current".equals(text(t, "status")) || RuleMatcher.AWAITING.equals(text(t, "status"))) {
                ((ObjectNode) t).put("status", "superseded");
            }
        }
        timeline.addObject().put("story_key", storyKey).put("statement", statement).put("status", status);
    }

    private static void codeRef(ObjectNode rule, MergeFactsDto f, DriftResult.CodeRef code) {
        if (code == null || code.getFile() == null || code.getLineStart() < 1) {
            return;
        }
        String service = text(rule, "service") == null ? f.getService() : text(rule, "service");
        if (!service.equals(f.getService())) {
            return; // the code is in another service's repo; this PR can't tell where
        }
        int end = Math.max(code.getLineStart(), code.getLineEnd());
        String sha = f.getState().getHeadSha();
        String url = "https://github.com/" + f.getOwner() + "/" + f.getService() + "/blob/" + sha + "/" + code.getFile()
                + "#L" + code.getLineStart() + (end > code.getLineStart() ? "-L" + end : "");
        rule.putObject("code_ref").put("file", code.getFile()).put("start_line", code.getLineStart()).put("end_line", end)
                .put("commit", sha).put("url", url);
    }

    private static void replaceOrAdd(ArrayNode array, JsonNode previous, ObjectNode item) {
        for (int i = 0; i < array.size(); i++) {
            if (array.get(i) == previous) {
                array.set(i, item);
                return;
            }
        }
        array.add(item);
    }

    /** By sprint, then project, then number, as seed_ledger.py sorts them; no sprint goes last. */
    private static void sortStories(ArrayNode stories) {
        List<JsonNode> sorted = new ArrayList<>();
        stories.forEach(sorted::add);
        sorted.sort(Comparator
                .comparingInt((JsonNode s) -> s.path("sprint").isNumber() ? s.path("sprint").asInt() : Integer.MAX_VALUE)
                .thenComparing(s -> project(text(s, "key")))
                .thenComparingInt(s -> number(text(s, "key"))));
        stories.removeAll();
        sorted.forEach(stories::add);
    }

    private static String project(String key) {
        int dash = key.indexOf('-');
        return dash < 0 ? key : key.substring(0, dash);
    }

    private static int number(String key) {
        try {
            return Integer.parseInt(key.substring(key.indexOf('-') + 1));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static JsonNode findBy(JsonNode array, String field, String value) {
        for (JsonNode item : array) {
            if (value.equals(text(item, field))) {
                return item;
            }
        }
        return null;
    }

    private static ArrayNode array(ObjectNode node, String field) {
        JsonNode existing = node.path(field);
        return existing.isArray() ? (ArrayNode) existing : node.putArray(field);
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.strip().equals(b.strip());
    }

    private static String sentence(String title) {
        if (title == null) {
            return "";
        }
        String t = title.strip();
        return t.endsWith(".") ? t : t + ".";
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }
}
