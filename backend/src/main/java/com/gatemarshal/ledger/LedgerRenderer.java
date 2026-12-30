package com.gatemarshal.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Writes the ledger's Markdown nodes from ledger.json, in the format scripts/seed_ledger.py
 * started (T34), so seeded nodes and nodes GateMarshal rewrites on merge look the same.
 */
public final class LedgerRenderer {

    private static final Pattern SNIPPET = Pattern.compile("```java\\n(.*?)\\n```", Pattern.DOTALL);

    private LedgerRenderer() {
    }

    static String rule(JsonNode index, JsonNode rule, String snippet) {
        List<String> body = new ArrayList<>();
        body.add("# " + text(rule, "key"));
        body.add("");
        if (RuleReview.DROPPED.equals(text(rule, "status"))) {
            JsonNode dropped = rule.path("dropped");
            body.add("**Dropped** (from " + origin(rule) + ") by " + text(dropped, "by") + " on "
                    + text(dropped, "on") + ": \"" + text(dropped, "reason") + "\". As extracted: " + text(rule, "statement"));
        } else if ("removed".equals(text(rule, "status"))) {
            body.add("**Removed** (by " + origin(rule) + "). Last rule: " + text(rule, "statement"));
        } else if (RuleMatcher.AWAITING.equals(text(rule, "status"))) {
            body.add("**Awaiting confirmation** (from " + origin(rule) + "): " + text(rule, "statement"));
            body.add("");
            body.add("New to the ledger: drift checks use it once a tech lead confirms it.");
        } else {
            body.add("**Current rule** (" + text(rule, "status") + ", from " + origin(rule) + "): "
                    + text(rule, "statement"));
        }
        body.add("");
        StringBuilder service = new StringBuilder("- Service: [[" + text(rule, "service") + "]]");
        for (JsonNode s : rule.path("services")) {
            if (!s.asString().equals(text(rule, "service"))) {
                service.append(", binds [[").append(s.asString()).append("]]");
            }
        }
        body.add(service.toString());
        JsonNode code = rule.path("code_ref");
        if (code.isObject()) {
            body.add("- Code: [`" + text(code, "file") + "` lines " + code.path("start_line").asInt() + "-"
                    + code.path("end_line").asInt() + "](" + text(code, "url") + ")");
        }
        body.add("- Recorded from: " + (!"baseline".equals(text(rule, "source")) ? "a merged PR checked by GateMarshal"
                : baselineDate(rule) != null ? "the day-one baseline, read from the code on " + baselineDate(rule)
                : "the baseline read at sprint " + index.path("baseline").path("sprint").asInt()));
        JsonNode confirmed = rule.path("confirmed");
        if (confirmed.isObject()) {
            body.add("- Confirmed by " + text(confirmed, "by") + " on " + text(confirmed, "on")
                    + (text(rule, "extracted_statement") != null ? ", reworded from: " + text(rule, "extracted_statement") : ""));
        }
        if (snippet != null) {
            body.add("");
            body.add("```java");
            body.add(snippet);
            body.add("```");
        }
        body.add("");
        body.add("## Timeline");
        body.add("");
        for (JsonNode t : rule.path("timeline")) {
            body.add(text(t, "story_key") == null
                    ? "- Baseline, read on " + text(t, "baseline") + " (" + text(t, "status") + "): " + text(t, "statement")
                    : "- Sprint " + sprintOf(index, text(t, "story_key")) + ", [[" + text(t, "story_key") + "]] ("
                            + text(t, "status") + "): " + text(t, "statement"));
        }
        JsonNode accepted = rule.path("accepted_drift");
        if (accepted.isObject()) {
            body.add("");
            body.add("## Accepted drift");
            body.add("");
            body.add("[[" + text(accepted, "story_key") + "]]: " + text(accepted, "what") + " Accepted by "
                    + text(accepted, "by") + ": \"" + text(accepted, "reason") + "\"");
        }
        return String.join("\n", body) + "\n";
    }

    static String service(JsonNode index, JsonNode service) {
        String name = text(service, "name");
        List<String> body = new ArrayList<>();
        body.add("# " + name);
        body.add("");
        body.add(nullToEmpty(text(service, "summary")));
        body.add("");
        body.add("- Squad: " + orNotSet(text(service, "squad")) + " · Tech lead: " + orNotSet(text(service, "tech_lead")));
        JsonNode own = service.path("baseline");
        body.add("- Baseline: " + (own.isObject()
                ? "read from the code on " + text(own, "read_on") + " at `" + shortSha(text(own, "commit")) + "` (" + own.path("files_read")
                        .asInt() + " files); its rules are confirmed or dropped on [the baseline issue](" + text(own, "issue_url") + ")"
                : text(index.path("baseline"), "note")));
        body.add("- Ledger built from main at `" + shortSha(text(service, "head")) + "`");
        body.add("");
        body.add("## Current rules");
        body.add("");
        for (JsonNode key : service.path("rules")) {
            JsonNode rule = find(index.path("rules"), key.asString());
            body.add("- [[" + key.asString() + "]]: " + (rule == null ? "" : text(rule, "statement")));
        }
        body.add("");
        body.add("## Story history");
        body.add("");
        for (JsonNode key : service.path("stories")) {
            JsonNode story = find(index.path("stories"), key.asString());
            body.add("- Sprint " + sprintOf(index, key.asString()) + ": [[" + key.asString() + "]] "
                    + (story == null ? "" : text(story, "summary")));
        }
        List<String> waiting = new ArrayList<>();
        for (JsonNode rule : index.path("rules")) {
            boolean binds = false;
            for (JsonNode s : rule.path("services")) {
                binds |= s.asString().equals(name);
            }
            if (binds && RuleMatcher.AWAITING.equals(text(rule, "status"))) {
                waiting.add("- [[" + text(rule, "key") + "]]: " + text(rule, "statement"));
            }
        }
        if (!waiting.isEmpty()) {
            body.add("");
            body.add("## Awaiting confirmation");
            body.add("");
            body.addAll(waiting);
        }
        List<String> accepted = new ArrayList<>();
        for (JsonNode key : service.path("stories")) {
            JsonNode story = find(index.path("stories"), key.asString());
            for (JsonNode a : story == null ? List.<JsonNode>of() : listOf(story.path("accepted_drifts"))) {
                accepted.add("- [[" + key.asString() + "]]: " + text(a, "title") + ". Accepted by " + text(a, "by")
                        + ": \"" + text(a, "reason") + "\"");
            }
        }
        if (!accepted.isEmpty()) {
            body.add("");
            body.add("## Accepted drifts");
            body.add("");
            body.addAll(accepted);
        }
        return String.join("\n", body) + "\n";
    }

    static String story(JsonNode index, JsonNode story, String storyText) {
        List<String> body = new ArrayList<>();
        body.add("# " + text(story, "key") + ": " + nullToEmpty(text(story, "summary")));
        body.add("");
        body.add("- Service: [[" + text(story, "service") + "]]"
                + (text(story, "epic") != null ? " · Epic: " + text(story, "epic") : ""));
        body.add("- Sprint " + sprintLabel(story) + " · " + text(story, "status") + " · "
                + (text(story, "resolution") != null ? text(story, "resolution") : "Merged"));
        JsonNode pr = story.path("pull_request");
        body.add(pr.isObject()
                ? "- Pull request: [#" + pr.path("number").asInt() + "](" + text(pr, "url") + ")"
                : "- Merged before GateMarshal was installed; its rules were read from the code at the baseline.");
        body.add("");
        body.add("## Rules");
        body.add("");
        if (story.path("rules").isEmpty()) {
            body.add("- (none recorded)");
        }
        for (JsonNode key : story.path("rules")) {
            JsonNode rule = find(index.path("rules"), key.asString());
            String status = rule == null ? null : text(rule, "status");
            body.add("- [[" + key.asString() + "]]" + (RuleMatcher.AWAITING.equals(status) ? " (awaiting confirmation)"
                    : RuleReview.DROPPED.equals(status) ? " (dropped)" : ""));
        }
        body.add("");
        body.add("## Story");
        body.add("");
        body.add(storyText == null || storyText.isBlank() ? "(The story text could not be read from the tracker.)"
                : storyText.strip());
        if (story.has("merged_commit")) {
            body.add("");
            body.add("## GateMarshal check");
            body.add("");
            body.add("Merged as `" + shortSha(text(story, "merged_commit")) + "` on " + text(story, "merged_on")
                    + ". Last check: commit `" + shortSha(text(story, "checked_commit")) + "`, verdict "
                    + text(story, "verdict") + ".");
            List<String> lines = new ArrayList<>();
            for (JsonNode f : story.path("fixed_drifts")) {
                lines.add("- Fixed before merge: " + f.asString());
            }
            for (JsonNode a : story.path("accepted_drifts")) {
                lines.add("- Accepted: " + text(a, "title") + ". By " + text(a, "by")
                        + (text(a, "commit") != null ? " on `" + shortSha(text(a, "commit")) + "`" : "")
                        + ": \"" + text(a, "reason") + "\"");
            }
            for (JsonNode o : story.path("open_drifts")) {
                lines.add("- Open at merge: " + o.asString());
            }
            if (!lines.isEmpty()) {
                body.add("");
                body.addAll(lines);
            }
            if (text(story, "release_note") != null) {
                body.add("");
                body.add("**Release note:** " + text(story, "release_note"));
            }
        }
        return String.join("\n", body) + "\n";
    }

    /** The story text in a story node, to keep it when the node is rewritten without the tracker. */
    public static String storyTextOf(String storyNode) {
        if (storyNode == null) {
            return null;
        }
        int start = storyNode.indexOf("\n## Story\n\n");
        if (start < 0) {
            return null;
        }
        String rest = storyNode.substring(start + "\n## Story\n\n".length());
        int end = rest.indexOf("\n\n## ");
        return (end < 0 ? rest : rest.substring(0, end)).strip();
    }

    /** The code snippet in a rule node, to keep it when the rule is rewritten without new code. */
    public static String snippetOf(String ruleNode) {
        if (ruleNode == null) {
            return null;
        }
        Matcher m = SNIPPET.matcher(ruleNode);
        return m.find() ? m.group(1) : null;
    }

    static JsonNode find(JsonNode array, String key) {
        for (JsonNode item : array) {
            if (key != null && key.equals(text(item, "key"))) {
                return item;
            }
        }
        return null;
    }

    private static List<JsonNode> listOf(JsonNode array) {
        List<JsonNode> list = new ArrayList<>();
        array.forEach(list::add);
        return list;
    }

    private static String sprintOf(JsonNode index, String storyKey) {
        JsonNode story = find(index.path("stories"), storyKey);
        return story == null ? "?" : sprintLabel(story);
    }

    private static String sprintLabel(JsonNode story) {
        JsonNode sprint = story.path("sprint");
        return sprint.isNumber() ? String.valueOf(sprint.asInt()) : "?";
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }

    /** The service of that name in the ledger's services, or null. */
    static JsonNode findService(JsonNode services, String name) {
        for (JsonNode s : services) {
            if (name != null && name.equals(text(s, "name"))) {
                return s;
            }
        }
        return null;
    }

    /** "[[PAY-7]]", or the day-one baseline for a rule read from the code (T39). */
    private static String origin(JsonNode rule) {
        String story = text(rule, "story_key");
        return story != null ? "[[" + story + "]]" : "the baseline read on " + baselineDate(rule);
    }

    /** The day a day-one baseline read this rule, or null for a rule from a story. */
    private static String baselineDate(JsonNode rule) {
        for (JsonNode t : rule.path("timeline")) {
            if (text(t, "baseline") != null) {
                return text(t, "baseline");
            }
        }
        return null;
    }

    private static String orNotSet(String s) {
        return s == null || s.isBlank() ? "not set" : s;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
