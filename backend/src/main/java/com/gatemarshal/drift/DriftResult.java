package com.gatemarshal.drift;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude's drift-check answer (prompts/schema.json), with a named getter per value. The JSON is
 * kept as-is so the raw result can be logged or stored later.
 */
public class DriftResult {

    public static final String NO_DRIFT = "no_drift";
    public static final String DRIFT = "drift";
    public static final String NEEDS_CLARIFICATION = "needs_clarification";
    public static final String NO_STORY = "no_story";
    /** Set by the guardrail (T19) when Claude found drifts but none of their evidence held. */
    public static final String UNVERIFIED = "unverified";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JsonNode root;

    public DriftResult(JsonNode root) {
        this.root = root;
    }

    public static DriftResult parse(String json) {
        return new DriftResult(JSON.readTree(json));
    }

    public JsonNode getRoot() {
        return root;
    }

    public String getVerdict() {
        return text(root, "verdict");
    }

    public String getSummary() {
        return text(root, "summary");
    }

    public String getStoryKey() {
        return text(root.path("story"), "key");
    }

    public String getStoryTitle() {
        return text(root.path("story"), "title");
    }

    public boolean isVagueStory() {
        return root.path("vague_story").path("is_vague").asBoolean(false);
    }

    public String getVagueReason() {
        return text(root.path("vague_story"), "reason");
    }

    public List<String> getClarifyingQuestions() {
        List<String> questions = new ArrayList<>();
        for (JsonNode q : root.path("vague_story").path("questions")) {
            questions.add(q.asString());
        }
        return List.copyOf(questions);
    }

    public List<Match> getMatches() {
        List<Match> matches = new ArrayList<>();
        for (JsonNode m : root.path("matches")) {
            matches.add(new Match(m));
        }
        return List.copyOf(matches);
    }

    public List<Drift> getDrifts() {
        List<Drift> drifts = new ArrayList<>();
        for (JsonNode d : root.path("drifts")) {
            drifts.add(new Drift(d));
        }
        return List.copyOf(drifts);
    }

    /** Drifts the guardrail could not verify: shown, never counted. */
    public List<Unverified> getUnverifiedDrifts() {
        List<Unverified> list = new ArrayList<>();
        for (JsonNode d : root.path("guardrail").path("unverified")) {
            list.add(new Unverified(d));
        }
        return List.copyOf(list);
    }

    /** The business rules the PR touches, as the code implements them after the merge. */
    public List<Rule> getRules() {
        List<Rule> rules = new ArrayList<>();
        for (JsonNode r : root.path("rules")) {
            rules.add(new Rule(r));
        }
        return List.copyOf(rules);
    }

    public String getReleaseNote() {
        return text(root, "release_note");
    }

    /** A business rule as the code implements it after the merge, and what the PR did to it. */
    public static class Rule {

        public static final String ADDED = "added";
        public static final String CHANGED = "changed";
        public static final String REMOVED = "removed";
        public static final String UNCHANGED = "unchanged";

        private final JsonNode node;

        Rule(JsonNode node) {
            this.node = node;
        }

        public String getKey() {
            return text(node, "key");
        }

        public String getStatement() {
            return text(node, "statement");
        }

        /** "added", "changed", "removed" or "unchanged". */
        public String getStatus() {
            return text(node, "status");
        }

        public String getStoryQuote() {
            return text(node, "story_quote");
        }

        /** Null when the rule was removed. */
        public CodeRef getCodeRef() {
            return CodeRef.of(node.path("code_ref"));
        }

        /** Set by the guardrail (T27) when the rule's code isn't where Claude said; null when it was found. */
        public String getUnverifiedReason() {
            return text(node, "unverified_reason");
        }
    }

    /** A place where the code does what the story asks. */
    public static class Match {

        private final JsonNode node;

        Match(JsonNode node) {
            this.node = node;
        }

        public String getRuleKey() {
            return text(node, "rule_key");
        }

        public String getStoryQuote() {
            return text(node, "story_quote");
        }

        public CodeRef getCodeRef() {
            return CodeRef.of(node.path("code_ref"));
        }

        public String getExplanation() {
            return text(node, "explanation");
        }
    }

    /** A difference between the story and the code: extra, missing or changed behaviour. */
    public static class Drift {

        private final JsonNode node;

        Drift(JsonNode node) {
            this.node = node;
        }

        /** "extra", "missing" or "changed". */
        public String getType() {
            return text(node, "type");
        }

        public String getRuleKey() {
            return text(node, "rule_key");
        }

        public String getTitle() {
            return text(node, "title");
        }

        /** Null for an extra drift that no story sentence covers. */
        public String getStoryQuote() {
            return text(node, "story_quote");
        }

        /** Null for a missing drift that has no code. */
        public CodeRef getCodeRef() {
            return CodeRef.of(node.path("code_ref"));
        }

        public String getExplanation() {
            return text(node, "explanation");
        }

        /** "high", "medium" or "low". */
        public String getConfidence() {
            return text(node, "confidence");
        }
    }

    /** A drift whose evidence did not hold, with the reason. */
    public static class Unverified extends Drift {

        private final JsonNode node;

        Unverified(JsonNode node) {
            super(node);
            this.node = node;
        }

        public String getReason() {
            return text(node, "unverified_reason");
        }
    }

    /** Lines in a file of the PR's head commit. */
    public static class CodeRef {

        private final JsonNode node;

        private CodeRef(JsonNode node) {
            this.node = node;
        }

        static CodeRef of(JsonNode node) {
            return node == null || node.isMissingNode() || node.isNull() ? null : new CodeRef(node);
        }

        public String getFile() {
            return text(node, "file");
        }

        public int getLineStart() {
            return node.path("line_start").asInt();
        }

        public int getLineEnd() {
            return node.path("line_end").asInt();
        }

        public String getSnippet() {
            return text(node, "snippet");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }
}
