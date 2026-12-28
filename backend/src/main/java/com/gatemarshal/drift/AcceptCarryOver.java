package com.gatemarshal.drift;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Carries accepted drifts from the previous check to a new one (T24): after a push or a re-run,
 * Claude reports the drifts again, often in other words. An accept moves to the new drift that is
 * clearly the same one; a drift that was fixed is gone, and so is its accept. When in doubt nothing
 * is carried: a reviewer accepting again is better than a drift accepted that nobody looked at.
 */
public final class AcceptCarryOver {

    private static final Set<String> STOP_WORDS = Set.of("the", "and", "for", "with", "from", "that", "this", "its",
            "are", "was", "not", "but", "into", "than", "now", "just", "only");

    private AcceptCarryOver() {
    }

    /** The accepts of {@code previous} that apply to {@code next}, numbered as in {@code next}. */
    public static List<DriftCheckState.Acceptance> carry(DriftCheckState previous, String storyKey, DriftResult next) {
        List<DriftCheckState.Acceptance> carried = new ArrayList<>();
        if (previous == null || previous.getAcceptances().isEmpty() || storyKey == null
                || !storyKey.equalsIgnoreCase(previous.getStoryKey()) || !DriftResult.DRIFT.equals(next.getVerdict())) {
            return carried;
        }
        List<DriftResult.Drift> oldDrifts = previous.getDrifts();
        List<DriftResult.Drift> newDrifts = next.getDrifts();
        Set<Integer> taken = new HashSet<>();
        for (DriftCheckState.Acceptance a : previous.getAcceptances()) {
            if (a.getDrift() < 1 || a.getDrift() > oldDrifts.size()) {
                continue;
            }
            DriftResult.Drift old = oldDrifts.get(a.getDrift() - 1);
            int best = -1;
            int bestScore = 0;
            for (int i = 0; i < newDrifts.size(); i++) {
                int score = taken.contains(i) ? 0 : sameness(old, newDrifts.get(i));
                if (score > bestScore) {
                    best = i;
                    bestScore = score;
                }
            }
            if (best >= 0) {
                taken.add(best);
                carried.add(a.toBuilder().drift(best + 1).title(newDrifts.get(best).getTitle()).build());
            }
        }
        carried.sort((x, y) -> Integer.compare(x.getDrift(), y.getDrift()));
        return carried;
    }

    /**
     * Titles of drifts fixed so far: those fixed before that are still gone, plus drifts of
     * {@code previous} with no counterpart in {@code next}. A drift that comes back is open again.
     */
    public static List<String> fixed(DriftCheckState previous, String storyKey, DriftResult next) {
        List<String> fixed = new ArrayList<>();
        if (previous == null || storyKey == null || !storyKey.equalsIgnoreCase(previous.getStoryKey())) {
            return fixed;
        }
        List<DriftResult.Drift> newDrifts = next.getDrifts();
        for (String title : previous.getFixedDrifts()) {
            boolean back = newDrifts.stream().anyMatch(d -> overlap(normalize(title), normalize(d.getTitle())) >= 0.5);
            if (!back && !fixed.contains(title)) {
                fixed.add(title);
            }
        }
        if (DriftResult.DRIFT.equals(previous.getResult().getVerdict())) {
            for (DriftResult.Drift old : previous.getDrifts()) {
                boolean stillThere = newDrifts.stream().anyMatch(d -> sameness(old, d) > 0);
                if (!stillThere && old.getTitle() != null && !fixed.contains(old.getTitle())) {
                    fixed.add(old.getTitle());
                }
            }
        }
        return fixed;
    }

    /**
     * 0 when the drifts are not the same one; higher is more sure. The same rule key is the surest
     * sign. Claude also makes up rule keys for rules the ledger doesn't have yet, so different keys
     * don't rule a match out; they only ask for more than similar titles.
     */
    static int sameness(DriftResult.Drift a, DriftResult.Drift b) {
        if (a.getType() != null && b.getType() != null && !a.getType().equalsIgnoreCase(b.getType())) {
            return 0;
        }
        boolean bothKeys = a.getRuleKey() != null && b.getRuleKey() != null;
        if (bothKeys && a.getRuleKey().equalsIgnoreCase(b.getRuleKey())) {
            return 4;
        }
        String quoteA = normalize(a.getStoryQuote());
        String quoteB = normalize(b.getStoryQuote());
        String titleA = normalize(a.getTitle());
        String titleB = normalize(b.getTitle());
        boolean sameQuote = !quoteA.isEmpty() && quoteA.equals(quoteB);
        double titles = overlap(titleA, titleB);
        int score;
        if (!titleA.isEmpty() && titleA.equals(titleB)) {
            score = 3;
        } else if (sameQuote && titles >= 0.3) {
            score = 3;
        } else if (titles >= 0.5) {
            score = sameQuote || sameFile(a, b) ? 2 : 1;
        } else {
            score = 0;
        }
        return bothKeys && score < 2 ? 0 : score;
    }

    private static boolean sameFile(DriftResult.Drift a, DriftResult.Drift b) {
        return a.getCodeRef() != null && b.getCodeRef() != null && a.getCodeRef().getFile() != null
                && a.getCodeRef().getFile().equals(b.getCodeRef().getFile());
    }

    /** Shared words over all words of two texts, ignoring case, punctuation, short and common words. */
    public static double wordOverlap(String a, String b) {
        return overlap(normalize(a), normalize(b));
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Shared words over all words (Jaccard), ignoring short and common words. */
    static double overlap(String a, String b) {
        Set<String> x = words(a);
        Set<String> y = words(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        Set<String> both = new HashSet<>(x);
        both.retainAll(y);
        Set<String> all = new HashSet<>(x);
        all.addAll(y);
        return (double) both.size() / all.size();
    }

    private static Set<String> words(String normalized) {
        return Arrays.stream(normalized.split(" "))
                .filter(w -> w.length() >= 3 && !STOP_WORDS.contains(w))
                .map(w -> w.endsWith("s") && w.length() > 4 ? w.substring(0, w.length() - 1) : w)
                .collect(Collectors.toSet());
    }

    /**
     * Confirms and drops of new rules from the previous check that still apply (T30): the same key,
     * or, since Claude may rename a rule between pushes, a new rule in the same file saying much
     * the same. A rule reworded by the reviewer keeps their wording.
     */
    public static List<DriftCheckState.RuleDecision> carryDecisions(DriftCheckState previous, String storyKey,
            DriftResult current, List<String> newRules) {
        List<DriftCheckState.RuleDecision> carried = new ArrayList<>();
        if (previous == null || !java.util.Objects.equals(previous.getStoryKey(), storyKey)) {
            return carried;
        }
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (DriftCheckState.RuleDecision d : previous.getRuleDecisions()) {
            String to = newRules.contains(d.getKey()) && !taken.contains(d.getKey()) ? d.getKey() : null;
            DriftResult.Rule before = previous.rule(d.getKey()).orElse(null);
            if (to == null && before != null) {
                for (DriftResult.Rule r : current.getRules()) {
                    if (newRules.contains(r.getKey()) && !taken.contains(r.getKey()) && sameFile(before, r)
                            && wordOverlap(before.getStatement(), r.getStatement()) >= 0.5) {
                        to = r.getKey();
                        break;
                    }
                }
            }
            if (to != null) {
                taken.add(to);
                carried.add(d.toBuilder().key(to).build());
            }
        }
        return carried;
    }

    private static boolean sameFile(DriftResult.Rule a, DriftResult.Rule b) {
        return a.getCodeRef() != null && b.getCodeRef() != null && a.getCodeRef().getFile() != null
                && a.getCodeRef().getFile().equals(b.getCodeRef().getFile());
    }
}
