package com.gatemarshal.drift;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What one drift check found and what reviewers did about it (T23): the result, the commit and
 * check run it belongs to, and the accepted drifts. Kept in a hidden block at the end of
 * GateMarshal's PR comment, so GitHub is the store and nothing is lost on restart.
 */
@Value
@Builder(toBuilder = true)
public class DriftCheckState {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String START = "<!-- gatemarshal:state ";
    private static final String END = " -->";
    private static final Pattern BLOCK = Pattern.compile(
            Pattern.quote(START) + "([A-Za-z0-9+/=]+) ([A-Za-z0-9+/=]+)" + Pattern.quote(END));

    String headSha;
    String storyKey;
    long checkRunId;
    String checkerDescription;
    String ambiguousNote;
    /** Said when part of a big PR was not sent to Claude (T42); null otherwise. */
    String contextNote;
    DriftResult result;
    @Singular
    List<Acceptance> acceptances;
    /** Titles of drifts an earlier check of this PR found and a later push fixed (T24), for the ledger (T26). */
    @Singular
    List<String> fixedDrifts;

    /** Keys (Claude's) of this PR's rules that are new to the ledger: each needs a confirm or a drop (T30). */
    @Singular
    List<String> newRules;
    @Singular
    List<RuleDecision> ruleDecisions;

    /** For drifts on a rule the ledger already holds: the story that set that rule (T28). */
    @Singular
    List<LedgerOrigin> ledgerOrigins;

    /** A current ledger rule a drift breaks, and the earlier story that set it (T28). */
    @Value
    @Builder(toBuilder = true)
    public static class LedgerOrigin {
        String ruleKey;
        String storyKey;
        Integer sprint;
        String statement;
        /** The epic when the story that set the rule is a sibling of the PR's story; else null (T29). */
        String epicKey;

        /** The same origins, each marked with the epic when its story is a sibling of {@code story}. */
        public static List<LedgerOrigin> markSiblings(List<LedgerOrigin> origins, com.gatemarshal.tracker.StoryDto story) {
            if (story == null || story.getEpicKey() == null) {
                return origins;
            }
            java.util.Set<String> siblings = new java.util.HashSet<>();
            story.getSiblings().forEach(s -> siblings.add(s.getKey()));
            return origins.stream()
                    .map(o -> siblings.contains(o.getStoryKey()) ? o.toBuilder().epicKey(story.getEpicKey()).build() : o)
                    .toList();
        }
    }

    public Optional<LedgerOrigin> originOf(String ruleKey) {
        return ruleKey == null ? Optional.empty() : ledgerOrigins.stream().filter(o -> ruleKey.equals(o.getRuleKey())).findFirst();
    }

    /** A reviewer's confirm or drop of one new rule, applied to the ledger when the PR merges (T30). */
    @Value
    @Builder(toBuilder = true)
    public static class RuleDecision {
        String key;
        boolean dropped;
        /** For a confirm: the reviewer's wording, or null to keep the extracted one. */
        String statement;
        /** For a drop: why. */
        String reason;
        String by;
        /** ISO-8601 time of the decision. */
        String at;
    }

    public Optional<RuleDecision> decisionOf(String ruleKey) {
        return ruleDecisions.stream().filter(d -> d.getKey().equals(ruleKey)).findFirst();
    }

    /** New rules nobody has confirmed or dropped yet, in order. */
    public List<String> pendingRules() {
        return newRules.stream().filter(k -> decisionOf(k).isEmpty()).toList();
    }

    /** The result's rule with this key. */
    public Optional<DriftResult.Rule> rule(String ruleKey) {
        return result.getRules().stream().filter(r -> ruleKey.equals(r.getKey())).findFirst();
    }

    /** One accepted drift. {@code drift} is its number in the comment, from 1. */
    @Value
    @Builder(toBuilder = true)
    public static class Acceptance {
        int drift;
        String title;
        String by;
        String reason;
        /** ISO-8601 time of the accept. */
        String at;
        /** The head commit when it was accepted; an accept carried to a later push keeps it (T24). */
        String commit;
    }

    public List<DriftResult.Drift> getDrifts() {
        return result.getDrifts();
    }

    /** True for a drift verdict, the only one a reviewer can accept. */
    public boolean isAcceptable() {
        return DriftResult.DRIFT.equals(result.getVerdict()) && !result.getDrifts().isEmpty();
    }

    public Optional<Acceptance> acceptanceOf(int driftNumber) {
        return acceptances.stream().filter(a -> a.getDrift() == driftNumber).findFirst();
    }

    /** Numbers of the drifts nobody has accepted yet, in order. */
    public List<Integer> openDrifts() {
        List<Integer> open = new ArrayList<>();
        for (int n = 1; n <= result.getDrifts().size(); n++) {
            if (acceptanceOf(n).isEmpty()) {
                open.add(n);
            }
        }
        return open;
    }

    /** Every drift is accepted, so the check passes. */
    public boolean isAllAccepted() {
        return isAcceptable() && openDrifts().isEmpty();
    }

    /**
     * The hidden block for the end of the comment, signed with {@code key}. People with write access
     * can edit any comment, so an unsigned block could be edited to fake an accept.
     */
    public String encode(byte[] key) {
        ObjectNode node = JSON.createObjectNode();
        node.put("head_sha", headSha);
        node.put("story_key", storyKey);
        node.put("check_run_id", checkRunId);
        node.put("checker", checkerDescription);
        if (contextNote != null) {
            node.put("context_note", contextNote);
        }
        if (ambiguousNote != null) {
            node.put("ambiguous_note", ambiguousNote);
        }
        node.set("result", result.getRoot());
        ArrayNode fixed = node.putArray("fixed");
        fixedDrifts.forEach(fixed::add);
        ArrayNode fresh = node.putArray("new_rules");
        newRules.forEach(fresh::add);
        ArrayNode decided = node.putArray("rule_decisions");
        for (RuleDecision d : ruleDecisions) {
            decided.addObject().put("key", d.getKey()).put("dropped", d.isDropped()).put("statement", d.getStatement())
                    .put("reason", d.getReason()).put("by", d.getBy()).put("at", d.getAt());
        }
        ArrayNode origins = node.putArray("ledger_origins");
        for (LedgerOrigin o : ledgerOrigins) {
            ObjectNode on = origins.addObject().put("rule_key", o.getRuleKey()).put("story_key", o.getStoryKey())
                    .put("statement", o.getStatement());
            if (o.getSprint() != null) {
                on.put("sprint", o.getSprint());
            }
            if (o.getEpicKey() != null) {
                on.put("epic_key", o.getEpicKey());
            }
        }
        ArrayNode accepted = node.putArray("accepted");
        for (Acceptance a : acceptances) {
            accepted.addObject().put("drift", a.getDrift()).put("title", a.getTitle()).put("by", a.getBy())
                    .put("reason", a.getReason()).put("at", a.getAt()).put("commit", a.getCommit());
        }
        byte[] json = JSON.writeValueAsString(node).getBytes(StandardCharsets.UTF_8);
        return START + Base64.getEncoder().encodeToString(json) + " " + Base64.getEncoder().encodeToString(sign(json, key)) + END;
    }

    /**
     * The state in a GateMarshal comment, or empty if it has none (e.g. posted before T23), cannot
     * be read, or its signature does not match (it was edited).
     */
    public static Optional<DriftCheckState> find(String commentBody, byte[] key) {
        if (commentBody == null) {
            return Optional.empty();
        }
        Matcher m = BLOCK.matcher(commentBody);
        if (!m.find()) {
            return Optional.empty();
        }
        try {
            byte[] json = Base64.getDecoder().decode(m.group(1));
            if (!java.security.MessageDigest.isEqual(sign(json, key), Base64.getDecoder().decode(m.group(2)))) {
                return Optional.empty();
            }
            JsonNode node = JSON.readTree(new String(json, StandardCharsets.UTF_8));
            DriftCheckStateBuilder state = DriftCheckState.builder()
                    .headSha(node.path("head_sha").asString(null))
                    .storyKey(node.path("story_key").asString(null))
                    .checkRunId(node.path("check_run_id").asLong(0))
                    .checkerDescription(node.path("checker").asString(null))
                    .ambiguousNote(node.path("ambiguous_note").asString(null))
                    .contextNote(node.path("context_note").asString(null))
                    .result(new DriftResult(node.path("result")));
            for (JsonNode f : node.path("fixed")) {
                state.fixedDrift(f.asString());
            }
            for (JsonNode k : node.path("new_rules")) {
                state.newRule(k.asString());
            }
            for (JsonNode d : node.path("rule_decisions")) {
                state.ruleDecision(RuleDecision.builder().key(d.path("key").asString(null)).dropped(d.path("dropped").asBoolean(false))
                        .statement(d.path("statement").asString(null)).reason(d.path("reason").asString(null))
                        .by(d.path("by").asString(null)).at(d.path("at").asString(null)).build());
            }
            for (JsonNode o : node.path("ledger_origins")) {
                state.ledgerOrigin(LedgerOrigin.builder().ruleKey(o.path("rule_key").asString(null))
                        .storyKey(o.path("story_key").asString(null))
                        .sprint(o.path("sprint").isNumber() ? o.path("sprint").asInt() : null)
                        .statement(o.path("statement").asString(null))
                        .epicKey(o.path("epic_key").asString(null)).build());
            }
            for (JsonNode a : node.path("accepted")) {
                state.acceptance(Acceptance.builder().drift(a.path("drift").asInt()).title(a.path("title").asString(null))
                        .by(a.path("by").asString(null)).reason(a.path("reason").asString(null))
                        .at(a.path("at").asString(null)).commit(a.path("commit").asString(null)).build());
            }
            return Optional.of(state.build());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static byte[] sign(byte[] data, byte[] key) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}
