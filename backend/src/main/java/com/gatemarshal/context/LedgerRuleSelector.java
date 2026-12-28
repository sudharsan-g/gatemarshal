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
        return select(rules, changedFiles, storyText, smallServiceLimit, Integer.MAX_VALUE);
    }

    /**
     * As above, then kept within {@code maxChars} of ledger block (T28: about 10k tokens). When over,
     * rules in a changed file go first, then rules that bind several services, then those sharing
     * the most terms with the story. The rules sent stay in ledger order, so a service's block is
     * the same from PR to PR and the prompt cache can reuse it.
     */
    public static List<LedgerRuleDto> select(List<LedgerRuleDto> rules, Collection<String> changedFiles, String storyText,
            int smallServiceLimit, int maxChars) {
        Set<String> terms = terms(storyText);
        boolean small = rules.size() <= smallServiceLimit;
        List<LedgerRuleDto> chosen = new ArrayList<>();
        java.util.Map<LedgerRuleDto, Integer> rank = new java.util.IdentityHashMap<>();
        int total = 0;
        for (LedgerRuleDto rule : rules) {
            boolean inChangedFile = rule.getCodeFile() != null && changedFiles.contains(rule.getCodeFile());
            boolean crossService = rule.getServices().size() > 1;
            Set<String> ruleTerms = terms((rule.getKey() == null ? "" : rule.getKey().replace('.', ' ').replace('_', ' '))
                    + " " + (rule.getStatement() == null ? "" : rule.getStatement()));
            ruleTerms.retainAll(terms);
            if (small || inChangedFile || crossService || !ruleTerms.isEmpty()) {
                chosen.add(rule);
                rank.put(rule, (inChangedFile ? 2000 : 0) + (crossService ? 1000 : 0) + Math.min(ruleTerms.size(), 999));
                total += size(rule);
            }
        }
        if (total <= maxChars) {
            return chosen;
        }
        List<LedgerRuleDto> byRank = new ArrayList<>(chosen);
        byRank.sort(java.util.Comparator.comparingInt((LedgerRuleDto r) -> rank.get(r)).reversed());
        Set<LedgerRuleDto> kept = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int used = 0;
        for (LedgerRuleDto rule : byRank) {
            if (used + size(rule) <= maxChars) {
                kept.add(rule);
                used += size(rule);
            }
        }
        return chosen.stream().filter(kept::contains).toList();
    }

    /** About what one rule takes in the ledger block. */
    static int size(LedgerRuleDto rule) {
        return 90 + length(rule.getKey()) + length(rule.getStatement()) + length(rule.getStoryKey()) + length(rule.getService())
                + length(rule.getCodeFile()) + rule.getServices().stream().mapToInt(s -> s.length() + 4).sum();
    }

    private static int length(String s) {
        return s == null ? 0 : s.length();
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
