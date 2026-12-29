package com.gatemarshal.ledger;

import static com.gatemarshal.ledger.LedgerRenderer.text;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.gatemarshal.drift.AcceptCarryOver;
import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.JsonNode;

/**
 * Finds the ledger rule a new-looking rule from Claude really is (T27). Claude is told to reuse
 * ledger keys but sometimes names the same rule anew, e.g. {@code confirmation.transaction_id} on
 * one run and {@code payment.confirmation_transaction_id} on the next. A rule matches when its key
 * terms, statement and code file agree enough; when unsure it stays new, and new rules wait for
 * the tech lead's confirmation, so a missed match is caught there.
 */
public final class RuleMatcher {

    static final String CURRENT = "current";
    static final String AWAITING = "awaiting_confirmation";
    private static final Set<String> AREA_WORDS = Set.of("contract", "rule", "rules");

    private RuleMatcher() {
    }

    /**
     * The PR's rules the ledger doesn't have yet (or still waits on), by Claude's key: a tech lead
     * confirms or drops each before the PR can merge (T30). Empty without a ledger.
     */
    public static List<String> newRules(List<DriftResult.Rule> rules, String ledgerJson, String service) {
        if (ledgerJson == null || rules.isEmpty()) {
            return List.of();
        }
        JsonNode ledgerRules = tools.jackson.databind.json.JsonMapper.builder().build().readTree(ledgerJson).path("rules");
        Map<String, String> aliases = aliases(rules, ledgerRules, service);
        List<String> fresh = new java.util.ArrayList<>();
        for (DriftResult.Rule rule : rules) {
            String key = rule.getKey();
            boolean addsOrChanges = DriftResult.Rule.ADDED.equals(rule.getStatus()) || DriftResult.Rule.CHANGED.equals(rule.getStatus());
            if (key == null || !key.matches(LedgerUpdate.RULE_KEY) || !addsOrChanges || rule.getUnverifiedReason() != null) {
                continue;
            }
            JsonNode known = null;
            for (JsonNode candidate : ledgerRules) {
                if (aliases.getOrDefault(key, key).equals(text(candidate, "key"))) {
                    known = candidate;
                }
            }
            if (known == null || AWAITING.equals(text(known, "status"))) {
                fresh.add(key);
            }
        }
        return fresh;
    }

    /**
     * For each drift on a rule the ledger already holds as current, the earlier story that set it
     * (T28): "this PR undoes PAY-6's rule", even when the PR's own story is met. A rule this PR's
     * story set itself is not an earlier rule. Empty without a ledger.
     */
    public static List<DriftCheckState.LedgerOrigin> origins(List<DriftResult.Drift> drifts, String ledgerJson, String storyKey,
            String service) {
        if (ledgerJson == null || drifts.isEmpty()) {
            return List.of();
        }
        JsonNode index = tools.jackson.databind.json.JsonMapper.builder().build().readTree(ledgerJson);
        List<DriftCheckState.LedgerOrigin> out = new java.util.ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DriftResult.Drift drift : drifts) {
            String key = drift.getRuleKey();
            if (key == null || !seen.add(key)) {
                continue;
            }
            JsonNode rule = ledgerRuleFor(key, index.path("rules"), service);
            String setBy = rule == null ? null : text(rule, "story_key");
            if (setBy == null || setBy.equals(storyKey)) {
                continue;
            }
            Integer sprint = null;
            for (JsonNode story : index.path("stories")) {
                if (setBy.equals(text(story, "key")) && story.path("sprint").isNumber()) {
                    sprint = story.path("sprint").asInt();
                }
            }
            // ruleKey stays Claude's key, which the drift carries; the statement is the ledger's.
            out.add(DriftCheckState.LedgerOrigin.builder().ruleKey(key).storyKey(setBy).sprint(sprint)
                    .statement(text(rule, "statement")).build());
        }
        return out;
    }

    /**
     * The current ledger rule a drift's key names: the same key, or else the one rule of this
     * service whose key terms contain all of the drift key's terms, a shortened form of it
     * ({@code payment.manager_approval} is {@code payment.manager_approval_over_50000}). Null when
     * none or more than one could be meant. A drift key with more terms than a ledger key is a
     * narrower, likely new rule ({@code payment.refund_payout_approver} is not
     * {@code payment.refund_payout}), so it gets none.
     */
    static JsonNode ledgerRuleFor(String key, JsonNode ledgerRules, String service) {
        for (JsonNode rule : ledgerRules) {
            if (key.equals(text(rule, "key"))) {
                return CURRENT.equals(text(rule, "status")) ? rule : null;
            }
        }
        Set<String> terms = keyTerms(key, service);
        if (terms.size() < 2) {
            return null;
        }
        JsonNode found = null;
        for (JsonNode rule : ledgerRules) {
            if (!CURRENT.equals(text(rule, "status")) || service == null || !binds(rule, service)) {
                continue;
            }
            Set<String> other = keyTerms(text(rule, "key"), service);
            if (other.size() >= 2 && other.containsAll(terms)) {
                if (found != null) {
                    return null;
                }
                found = rule;
            }
        }
        return found;
    }

    /** Claude's key to the ledger key it stands for, for each rule that matches one under another key. */
    static Map<String, String> aliases(List<DriftResult.Rule> rules, JsonNode ledgerRules, String service) {
        Set<String> known = new HashSet<>();
        for (JsonNode rule : ledgerRules) {
            known.add(text(rule, "key"));
        }
        Set<String> taken = rules.stream().map(DriftResult.Rule::getKey).filter(known::contains).collect(Collectors.toSet());
        Map<String, String> aliases = new HashMap<>();
        for (DriftResult.Rule rule : rules) {
            if (rule.getKey() == null || known.contains(rule.getKey()) || DriftResult.Rule.REMOVED.equals(rule.getStatus())) {
                continue;
            }
            String best = null;
            double bestScore = 0;
            for (JsonNode candidate : ledgerRules) {
                String key = text(candidate, "key");
                if (taken.contains(key) || !binds(candidate, service) || !live(candidate)) {
                    continue;
                }
                double score = score(rule, candidate, service);
                if (score > bestScore) {
                    best = key;
                    bestScore = score;
                }
            }
            if (best != null) {
                aliases.put(rule.getKey(), best);
                taken.add(best);
            }
        }
        return aliases;
    }

    /** 0 when not the same rule; higher is surer. */
    static double score(DriftResult.Rule rule, JsonNode candidate, String service) {
        double keys = jaccard(keyTerms(rule.getKey(), service), keyTerms(text(candidate, "key"), service));
        double statements = AcceptCarryOver.wordOverlap(rule.getStatement(), text(candidate, "statement"));
        boolean sameFile = rule.getCodeRef() != null && rule.getCodeRef().getFile() != null
                && rule.getCodeRef().getFile().equals(text(candidate.path("code_ref"), "file"));
        boolean same = keys >= 0.6 && (statements >= 0.25 || sameFile)
                || statements >= 0.5 && sameFile
                || statements >= 0.7;
        return same ? keys + statements + (sameFile ? 0.5 : 0) : 0;
    }

    /** The words of a key that say what it governs: "payment.confirmation_transaction_id" is confirmation, transaction, id. */
    static Set<String> keyTerms(String key, String service) {
        if (key == null) {
            return Set.of();
        }
        String area = service == null ? "" : service.toLowerCase(Locale.ROOT).replace("-service", "");
        return Arrays.stream(key.toLowerCase(Locale.ROOT).split("[._\\-]+"))
                .filter(t -> t.length() >= 2 && !t.equals(area) && !AREA_WORDS.contains(t))
                .collect(Collectors.toSet());
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> both = new HashSet<>(a);
        both.retainAll(b);
        Set<String> all = new HashSet<>(a);
        all.addAll(b);
        return (double) both.size() / all.size();
    }

    private static boolean binds(JsonNode rule, String service) {
        for (JsonNode s : rule.path("services")) {
            if (s.asString().equals(service)) {
                return true;
            }
        }
        return service.equals(text(rule, "service"));
    }

    private static boolean live(JsonNode rule) {
        String status = text(rule, "status");
        return status == null || CURRENT.equals(status) || AWAITING.equals(status);
    }
}
