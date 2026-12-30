package com.gatemarshal.ledger;

import static com.gatemarshal.ledger.LedgerRenderer.find;
import static com.gatemarshal.ledger.LedgerRenderer.text;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A tech lead confirms or drops the rules a merged PR added to the ledger (T30). Confirmed rules
 * become current, so drift checks use them; a confirm can reword the rule. Dropped rules leave the
 * ledger's live rules with the reason. Pure, like {@link LedgerUpdate}.
 */
public final class RuleReview {

    static final String DROPPED = "dropped";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private RuleReview() {
    }

    /** What the tech lead asked for. */
    @Value
    @Builder
    public static class Request {
        /** The merged PR, as the ledger links it. */
        String pullRequestUrl;
        boolean drop;
        @Singular
        List<String> ruleKeys;
        boolean allRules;
        /** For a confirm of one rule: the new wording. */
        String statement;
        /** For a drop: why. */
        String reason;
        String by;
        LocalDate on;
    }

    /** The change to commit, or why there is none (said to the tech lead as is). */
    @Value
    @Builder
    public static class Outcome {
        LedgerChangeDto change;
        String problem;
    }

    public static Outcome apply(String ledgerJson, Request req, Function<String, Optional<String>> currentFile) {
        ObjectNode index = (ObjectNode) JSON.readTree(ledgerJson);
        ArrayNode rules = (ArrayNode) index.path("rules");
        JsonNode story = null;
        for (JsonNode s : index.path("stories")) {
            if (req.getPullRequestUrl().equals(text(s.path("pull_request"), "url"))) {
                story = s;
            }
        }
        // Or the baseline issue of a service read on day one (T39): its rules have no story.
        JsonNode baselineOf = null;
        for (JsonNode s : index.path("services")) {
            if (story == null && req.getPullRequestUrl().equals(text(s.path("baseline"), "issue_url"))) {
                baselineOf = s;
            }
        }
        if (story == null && baselineOf == null) {
            return problem("This PR isn't in the ledger, so it has no rules to confirm. GateMarshal records a PR when it "
                    + "merges into main after a drift check.");
        }
        String storyKey = story == null ? null : text(story, "key");
        String baselineService = baselineOf == null ? null : text(baselineOf, "name");
        String owner = story != null ? storyKey : baselineService + "'s baseline";
        java.util.function.Predicate<JsonNode> owns = story != null
                ? r -> storyKey.equals(text(r, "story_key"))
                : r -> BaselineUpdate.SOURCE.equals(text(r, "source")) && text(r, "story_key") == null
                        && baselineService.equals(text(r, "service"));
        List<String> waiting = new ArrayList<>();
        for (JsonNode rule : rules) {
            if (RuleMatcher.AWAITING.equals(text(rule, "status")) && owns.test(rule)) {
                waiting.add(text(rule, "key"));
            }
        }
        String waitingList = waiting.isEmpty() ? "No rules from " + owner + " are waiting for confirmation."
                : "Waiting for confirmation: " + waiting.stream().map(k -> "`" + k + "`").collect(Collectors.joining(", ")) + ".";

        List<String> targets = new ArrayList<>(req.isAllRules() ? waiting : req.getRuleKeys());
        if (targets.isEmpty()) {
            return problem(req.isAllRules() ? waitingList : "Say which rule: `/gatemarshal " + (req.isDrop() ? "drop" : "confirm")
                    + " <rule key>`. " + waitingList);
        }
        for (String key : targets) {
            JsonNode rule = find(rules, key);
            if (rule == null) {
                return problem("There is no rule `" + key + "` in the ledger. " + waitingList);
            }
            if (!RuleMatcher.AWAITING.equals(text(rule, "status"))) {
                return problem("`" + key + "` isn't waiting for confirmation: it is " + text(rule, "status").replace('_', ' ') + ".");
            }
            if (!owns.test(rule)) {
                return problem("`" + key + "` came from " + (text(rule, "story_key") != null ? text(rule, "story_key")
                        + "; confirm or drop it on that story's PR." : text(rule, "service")
                        + "'s baseline; confirm or drop it on that service's baseline issue."));
            }
        }
        if (req.getStatement() != null && (targets.size() != 1 || req.getStatement().isBlank())) {
            return problem("Reword one rule at a time: `/gatemarshal confirm <rule key> as <rule in your words>`.");
        }
        if (req.isDrop() && (req.getReason() == null || req.getReason().isBlank())) {
            return problem("A reason is required to drop a rule: `/gatemarshal drop " + targets.get(0) + " <reason>`.");
        }

        for (String key : targets) {
            ObjectNode rule = (ObjectNode) find(rules, key);
            String status = req.isDrop() ? DROPPED : RuleMatcher.CURRENT;
            ObjectNode entry = null;
            for (JsonNode t : rule.path("timeline")) {
                if (java.util.Objects.equals(storyKey, text(t, "story_key")) && RuleMatcher.AWAITING.equals(text(t, "status"))) {
                    entry = (ObjectNode) t;
                }
            }
            if (req.getStatement() != null) {
                rule.put("extracted_statement", text(rule, "statement"));
                rule.put("statement", req.getStatement());
            }
            if (entry != null) {
                entry.put("status", status).put("statement", text(rule, "statement"));
            }
            rule.put("status", status);
            ObjectNode review = rule.putObject(req.isDrop() ? "dropped" : "confirmed")
                    .put("by", "@" + req.getBy()).put("on", req.getOn().toString());
            if (req.isDrop()) {
                review.put("reason", req.getReason());
            }
        }

        // Nodes: the rules, the story (its rule list shows what still waits) and every service the rules bind.
        LedgerChangeDto.LedgerChangeDtoBuilder change = LedgerChangeDto.builder();
        Set<String> services = new LinkedHashSet<>();
        for (String key : targets) {
            JsonNode rule = find(rules, key);
            String path = "rules/" + key + ".md";
            change.file(path, LedgerRenderer.rule(index, rule, LedgerRenderer.snippetOf(currentFile.apply(path).orElse(null))));
            for (JsonNode s : rule.path("services")) {
                services.add(s.asString());
            }
        }
        if (story != null) {
            String storyNode = text(story, "node");
            change.file(storyNode, LedgerRenderer.story(index, story,
                    LedgerRenderer.storyTextOf(currentFile.apply(storyNode).orElse(null))));
        }
        for (String name : services) {
            for (JsonNode s : index.path("services")) {
                if (name.equals(text(s, "name"))) {
                    LedgerUpdate.refreshRules((ObjectNode) s, rules);
                    change.file(text(s, "node"), LedgerRenderer.service(index, s));
                }
            }
        }
        change.file("ledger.json", PythonJson.write(index));
        String what = targets.size() == 1 ? "rule " + targets.get(0) : targets.size() + " rules";
        return Outcome.builder().change(change.message(owner + ": " + what + (req.isDrop() ? " dropped" : " confirmed")
                + " by @" + req.getBy() + (req.getStatement() != null ? " (reworded)" : "")).build()).build();
    }

    /** How many rules from the merged PR or baseline issue at this link are still waiting for confirmation. */
    public static int waitingOn(String ledgerJson, String url) {
        Request probe = Request.builder().pullRequestUrl(url).allRules(true).by("-").on(LocalDate.EPOCH).build();
        Outcome outcome = apply(ledgerJson, probe, path -> Optional.empty());
        return outcome.getChange() == null ? 0 : outcome.getChange().getFiles().keySet().stream()
                .filter(f -> f.startsWith("rules/")).mapToInt(f -> 1).sum();
    }

    private static Outcome problem(String text) {
        return Outcome.builder().problem(text).build();
    }
}
