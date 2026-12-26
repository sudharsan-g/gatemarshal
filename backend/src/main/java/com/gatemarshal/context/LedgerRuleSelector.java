package com.gatemarshal.context;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Picks the ledger rules Claude sees for one PR (T17). A small service sends all its current
 * rules; a big one sends the rules whose code is in a changed file or that share a key term
 * with the story and PR, plus every rule that binds more than one service (a contract between
 * services is cheap to send and expensive to miss). Never picks by story key: a PR for PAY-185 that removes PAY-140's rule
 * must still see PAY-140's rule.
 */
public final class LedgerRuleSelector {

    private static final Set<String> STOP_WORDS = Set.of("the", "and", "for", "with", "that", "this", "from", "when",
            "then", "into", "only", "each", "every", "after", "before", "should", "must", "will", "have", "has", "are",
            "was", "were", "been", "being", "not", "can", "may", "per", "than", "they", "them", "their", "there", "which",
            "while", "also", "more", "most", "less", "least", "any", "all", "its", "our", "your", "you", "who", "what",
            "rule", "rules", "story", "service", "owner", "reporter", "developer", "squad", "plan", "add", "make", "use");

    private LedgerRuleSelector() {
    }

    public static List<LedgerRuleDto> select(List<LedgerRuleDto> rules, Collection<String> changedFiles, String storyText,
            int smallServiceLimit) {
        if (rules.size() <= smallServiceLimit) {
            return rules;
        }
        Set<String> terms = terms(storyText);
        List<LedgerRuleDto> chosen = new ArrayList<>();
        for (LedgerRuleDto rule : rules) {
            boolean inChangedFile = rule.getCodeFile() != null && changedFiles.contains(rule.getCodeFile());
            boolean crossService = rule.getServices().size() > 1;
            Set<String> ruleTerms = terms((rule.getKey() == null ? "" : rule.getKey().replace('.', ' ').replace('_', ' '))
                    + " " + (rule.getStatement() == null ? "" : rule.getStatement()));
            ruleTerms.retainAll(terms);
            if (inChangedFile || crossService || !ruleTerms.isEmpty()) {
                chosen.add(rule);
            }
        }
        return chosen;
    }

    /** Lower-case words of 4+ letters, minus common words, with a trailing plural "s" dropped. */
    static Set<String> terms(String text) {
        Set<String> terms = new HashSet<>();
        if (text == null) {
            return terms;
        }
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            if (word.length() < 4 || STOP_WORDS.contains(word)) {
                continue;
            }
            terms.add(word.endsWith("s") && word.length() > 4 ? word.substring(0, word.length() - 1) : word);
        }
        return terms;
    }
}
