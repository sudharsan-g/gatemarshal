package com.gatemarshal.dashboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gatemarshal.dashboard.AskDtos.AskSourceDto;

/**
 * Picks the ledger entries that bear on a question: words weighted by how rare they are across the
 * ledger (so "payment" counts less than "timeout"), a strong boost for an entry whose story or rule
 * key the question names, and a small one for the service it names. No embeddings: the ledger is
 * small and its wording is the team's own.
 */
public final class AskRetriever {

    private static final Pattern WORD = Pattern.compile("[a-z0-9]+(?:[._-][a-z0-9]+)*");
    private static final Pattern DIGIT_COMMA = Pattern.compile("(?<=\\d),(?=\\d{3})");
    private static final Set<String> STOP = Set.of("the", "and", "for", "are", "was", "were", "what", "which", "who",
            "whom", "why", "how", "when", "where", "does", "did", "has", "have", "had", "can", "could", "with", "this",
            "that", "these", "those", "from", "into", "about", "any", "all", "there", "their", "its", "our", "you",
            "your", "they", "them", "not", "but", "than", "then", "now", "today", "will", "would", "should", "much",
            "many", "get", "got", "say", "says", "tell", "show", "list", "give", "rule", "rules", "story", "stories",
            "ledger", "gatemarshal");

    private AskRetriever() {
    }

    /** The best {@code limit} sources for the question, best first; none when nothing matches. */
    public static List<AskSourceDto> retrieve(List<AskSourceDto> sources, String question, int limit) {
        Set<String> asked = words(question);
        String q = normalize(question);
        Map<String, Set<String>> docWords = new HashMap<>();
        Map<String, Integer> docFrequency = new HashMap<>();
        for (AskSourceDto s : sources) {
            Set<String> w = words(s.getText());
            docWords.put(s.getId(), w);
            w.forEach(word -> docFrequency.merge(word, 1, Integer::sum));
        }
        int n = Math.max(sources.size(), 1);
        List<Scored> scored = new ArrayList<>();
        for (AskSourceDto s : sources) {
            double score = 0;
            Set<String> w = docWords.get(s.getId());
            for (String word : asked) {
                if (w.contains(word)) {
                    score += Math.log(1.0 + n / (double) docFrequency.get(word));
                }
            }
            if (s.getRef() != null && containsKey(q, s.getRef().toLowerCase(Locale.ROOT))) {
                score += "drift".equals(s.getKind()) ? 4 : 8;
            }
            if (score > 0 && s.getService() != null && q.contains(s.getService().replace("-service", ""))) {
                score += 0.5;
            }
            if (score > 0) {
                scored.add(new Scored(s, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<AskSourceDto> out = new ArrayList<>();
        for (Scored s : scored) {
            if (out.size() >= limit) {
                break;
            }
            out.add(s.source());
        }
        return out;
    }

    private static boolean containsKey(String question, String key) {
        Matcher m = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(key) + "(?![a-z0-9])").matcher(question);
        return m.find();
    }

    /** Lower-case words and their singulars ("retries" -> "retry"), "2,000" read as "2000", stop words left out. */
    static Set<String> words(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        Matcher m = WORD.matcher(normalize(text));
        while (m.find()) {
            String token = m.group();
            Set<String> parts = new HashSet<>();
            parts.add(token);
            for (String piece : token.split("[._-]")) {
                parts.add(piece);
            }
            for (String p : parts) {
                if (p.length() < 3 && !p.chars().allMatch(Character::isDigit) || STOP.contains(p)) {
                    continue;
                }
                out.add(singular(p));
            }
        }
        return out;
    }

    private static String normalize(String text) {
        return DIGIT_COMMA.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static String singular(String word) {
        if (word.length() > 4 && word.endsWith("ies")) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    private static final class Scored {
        private final AskSourceDto source;
        private final double score;

        private Scored(AskSourceDto source, double score) {
            this.source = source;
            this.score = score;
        }

        AskSourceDto source() {
            return source;
        }

        double score() {
            return score;
        }
    }
}
