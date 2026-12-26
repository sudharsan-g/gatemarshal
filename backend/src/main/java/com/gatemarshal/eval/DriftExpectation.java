package com.gatemarshal.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.gatemarshal.drift.DriftResult;

import tools.jackson.databind.JsonNode;

/**
 * A drift a case expects: found when the drift's rule_key is one of {@code rule_keys}, or when
 * its text (title, explanation, story quote, code) holds every {@code all_of} term. A term lists
 * alternatives split by "|", matched case-insensitively as text.
 */
public class DriftExpectation {

    private final JsonNode node;

    public DriftExpectation(JsonNode node) {
        this.node = node;
    }

    public String getId() {
        return node.path("id").asString();
    }

    public List<String> getRuleKeys() {
        List<String> keys = new ArrayList<>();
        node.path("rule_keys").forEach(k -> keys.add(k.asString()));
        return keys;
    }

    public List<String> getAllOf() {
        List<String> terms = new ArrayList<>();
        node.path("all_of").forEach(t -> terms.add(t.asString()));
        return terms;
    }

    public boolean matches(DriftResult.Drift drift) {
        if (drift.getRuleKey() != null && getRuleKeys().contains(drift.getRuleKey())) {
            return true;
        }
        List<String> terms = getAllOf();
        if (terms.isEmpty()) {
            return false;
        }
        String text = text(drift);
        for (String term : terms) {
            boolean any = false;
            for (String alternative : term.toLowerCase(Locale.ROOT).split("\\|")) {
                if (!alternative.isBlank() && text.contains(alternative.strip())) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                return false;
            }
        }
        return true;
    }

    private static String text(DriftResult.Drift drift) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {drift.getTitle(), drift.getExplanation(), drift.getStoryQuote(),
                drift.getCodeRef() == null ? null : drift.getCodeRef().getSnippet()}) {
            if (part != null) {
                text.append(part).append('\n');
            }
        }
        return text.toString().toLowerCase(Locale.ROOT);
    }
}
