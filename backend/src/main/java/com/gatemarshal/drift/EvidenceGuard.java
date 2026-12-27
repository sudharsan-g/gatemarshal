package com.gatemarshal.drift;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Guardrails on Claude's answer (T19), applied before anything is posted. Claude is asked to quote
 * the story and the code; this checks that it did:
 * <ul>
 * <li>A story quote must be in the story (summary, description, plan) or in a ledger rule sent.</li>
 * <li>A code snippet must be in that file at the head commit. Wrong line numbers are corrected.</li>
 * <li>A drift that fails either check is moved to {@code guardrail.unverified}: shown in the comment,
 * never counted. If every drift fails, the verdict becomes {@link DriftResult#UNVERIFIED}.</li>
 * <li>A vague story cannot pass: {@code no_drift} becomes {@code needs_clarification}.</li>
 * <li>With no story text at all, quotes cannot be checked and {@code no_drift} becomes {@code no_story}.</li>
 * </ul>
 */
public final class EvidenceGuard {

    private static final Pattern LINE_PREFIX = Pattern.compile("^\\s*\\d+\\|\\s?");
    private static final Pattern BULLET = Pattern.compile("(^|\\s)([-*•]|\\d+\\.)\\s+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private EvidenceGuard() {
    }

    /** What the answer is checked against. */
    @Value
    @Builder
    public static class Sources {
        /** Story summary, description and plan; null when there is no story text. */
        String storyText;
        @Singular
        List<String> ledgerStatements;
        /** Head-commit content of a file in the PR's repo, by path. */
        Function<String, Optional<String>> files;
    }

    /** What the guard changed, for the log. */
    @Value
    @Builder
    public static class Outcome {
        DriftResult result;
        int verifiedDrifts;
        int unverifiedDrifts;
        int droppedMatches;
        int correctedRefs;
        String verdictChange;
        /** Rules whose code wasn't found: the ledger doesn't record them (T27). */
        int unverifiedRules;

        public String getSummary() {
            return String.format("guardrail: %d drifts verified, %d unverified, %d matches dropped, %d line refs corrected%s%s",
                    verifiedDrifts, unverifiedDrifts, droppedMatches, correctedRefs,
                    unverifiedRules == 0 ? "" : ", " + unverifiedRules + " rules without verified code",
                    verdictChange == null ? "" : ", " + verdictChange);
        }
    }

    /** Sources for one check: the story's summary, description and plan, the ledger rules sent and the files. */
    public static Sources sources(com.gatemarshal.tracker.StoryDto story, com.gatemarshal.context.DriftContextDto context,
            Function<String, Optional<String>> fetch) {
        return Sources.builder()
                .storyText(story == null ? null : String.join("\n", nullToEmpty(story.getSummary()),
                        nullToEmpty(story.getDescription()), nullToEmpty(story.getPlan())))
                .ledgerStatements(context.getLedgerStatements())
                .files(path -> {
                    String known = context.getFileContents().get(path);
                    return known != null ? Optional.of(known) : fetch.apply(path);
                })
                .build();
    }

    public static Outcome apply(DriftResult result, Sources sources) {
        ObjectNode root = (ObjectNode) result.getRoot().deepCopy();
        boolean hasStory = sources.getStoryText() != null && !sources.getStoryText().isBlank();
        String quoteSource = normalizeText((hasStory ? sources.getStoryText() : "") + "\n"
                + String.join("\n", sources.getLedgerStatements()));
        int[] corrected = {0};

        ArrayNode kept = root.arrayNode();
        ArrayNode unverified = root.arrayNode();
        for (JsonNode drift : root.path("drifts")) {
            ObjectNode copy = (ObjectNode) drift.deepCopy();
            String problem = problem(copy, quoteSource, hasStory, sources, corrected);
            if (problem == null) {
                kept.add(copy);
            } else {
                copy.put("unverified_reason", problem);
                unverified.add(copy);
            }
        }
        ArrayNode matches = root.arrayNode();
        int dropped = 0;
        for (JsonNode match : root.path("matches")) {
            ObjectNode copy = (ObjectNode) match.deepCopy();
            if (problem(copy, quoteSource, hasStory, sources, corrected) == null) {
                matches.add(copy);
            } else {
                dropped++;
            }
        }
        root.set("drifts", kept);
        root.set("matches", matches);

        // Rules go into the ledger on merge (T26), so their code must be where Claude says (T27).
        int unverifiedRules = 0;
        if (root.path("rules").isArray()) {
            ArrayNode rules = root.arrayNode();
            for (JsonNode rule : root.path("rules")) {
                ObjectNode copy = (ObjectNode) rule.deepCopy();
                JsonNode code = copy.path("code_ref");
                String problem = code.isObject() ? codeProblem((ObjectNode) code, sources.getFiles(), corrected)
                        : DriftResult.Rule.REMOVED.equals(text(copy, "status")) ? null : "the rule has no code reference";
                if (problem != null) {
                    copy.put("unverified_reason", problem);
                    unverifiedRules++;
                }
                rules.add(copy);
            }
            root.set("rules", rules);
        }

        String verdict = text(root, "verdict");
        String change = null;
        if (DriftResult.DRIFT.equals(verdict) && kept.isEmpty() && !unverified.isEmpty()) {
            change = "verdict drift -> unverified";
            root.put("verdict", DriftResult.UNVERIFIED);
        } else if (DriftResult.NO_DRIFT.equals(verdict) && !hasStory) {
            change = "verdict no_drift -> no_story (no story text)";
            root.put("verdict", DriftResult.NO_STORY);
        } else if (DriftResult.NO_DRIFT.equals(verdict) && root.path("vague_story").path("is_vague").asBoolean(false)) {
            change = "verdict no_drift -> needs_clarification (vague story)";
            root.put("verdict", DriftResult.NEEDS_CLARIFICATION);
        }
        ObjectNode guard = root.putObject("guardrail");
        guard.set("unverified", unverified);
        guard.put("dropped_matches", dropped);
        guard.put("corrected_refs", corrected[0]);
        guard.put("story_available", hasStory);

        return Outcome.builder()
                .result(new DriftResult(root))
                .verifiedDrifts(kept.size())
                .unverifiedDrifts(unverified.size())
                .droppedMatches(dropped)
                .correctedRefs(corrected[0])
                .unverifiedRules(unverifiedRules)
                .verdictChange(change)
                .build();
    }

    /** Null when the evidence holds; else why not. May correct the code_ref's lines in place. */
    private static String problem(ObjectNode item, String quoteSource, boolean hasStory, Sources sources, int[] corrected) {
        String type = text(item, "type");
        String quote = text(item, "story_quote");
        JsonNode code = item.path("code_ref");
        boolean hasCode = code.isObject();
        if (("missing".equals(type) || "changed".equals(type)) && quote == null) {
            return "no story quote for a " + type + " drift";
        }
        if (("extra".equals(type) || "changed".equals(type)) && !hasCode) {
            return "no code for an " + type + " drift";
        }
        if (quote != null && !quoteFound(quote, quoteSource)) {
            return hasStory ? "the quoted words are not in the story" : "there is no story text to check the quote against";
        }
        if (hasCode) {
            return codeProblem((ObjectNode) code, sources.getFiles(), corrected);
        }
        return null;
    }

    static boolean quoteFound(String quote, String normalizedSource) {
        String q = normalizeText(quote).replaceAll("^[\"']+|[\"'.]+$", "").strip();
        if (q.isEmpty()) {
            return false;
        }
        int from = 0;
        for (String part : q.split("\\s*\\.\\.\\.\\s*")) {
            String p = part.replaceAll("^[\"'.]+|[\"'.]+$", "").strip();
            if (p.length() < 3) {
                continue;
            }
            int at = normalizedSource.indexOf(p, from);
            if (at < 0) {
                return false;
            }
            from = at + p.length();
        }
        return true;
    }

    static String normalizeText(String text) {
        String t = text.toLowerCase()
                .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
                .replace('–', '-').replace('—', '-').replace("…", "...")
                .replace("**", "").replace("`", "");
        StringBuilder out = new StringBuilder();
        for (String line : t.split("\n")) {
            out.append(BULLET.matcher(" " + line).replaceAll(" ")).append(' ');
        }
        return SPACES.matcher(out).replaceAll(" ").strip();
    }

    static String codeProblem(ObjectNode code, Function<String, Optional<String>> files, int[] corrected) {
        String file = text(code, "file");
        if (file == null) {
            return "the code reference has no file";
        }
        Optional<String> content = files.apply(file);
        if (content.isEmpty()) {
            return file + " is not in this commit";
        }
        List<String> snippet = new ArrayList<>();
        for (String line : nullToEmpty(text(code, "snippet")).split("\n")) {
            String n = normalizeCode(LINE_PREFIX.matcher(line).replaceFirst(""));
            if (!n.isEmpty()) {
                snippet.add(n);
            }
        }
        if (snippet.isEmpty()) {
            return "the code reference has no snippet";
        }
        String[] lines = content.get().split("\n", -1);
        List<Integer> numbers = new ArrayList<>();
        List<String> body = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String n = normalizeCode(lines[i]);
            if (!n.isEmpty()) {
                numbers.add(i + 1);
                body.add(n);
            }
        }
        int start = code.path("line_start").asInt(0);
        int end = Math.max(start, code.path("line_end").asInt(start));
        int best = -1;
        for (int i = 0; i + snippet.size() <= body.size(); i++) {
            if (matchesAt(body, i, snippet)) {
                if (best < 0 || Math.abs(numbers.get(i) - start) < Math.abs(numbers.get(best) - start)) {
                    best = i;
                }
            }
        }
        if (best < 0 && snippet.size() == 1) {
            // One line quoted in part: accept it inside the cited range.
            for (int i = 0; i < body.size(); i++) {
                if (body.get(i).contains(snippet.get(0)) && (best < 0
                        || Math.abs(numbers.get(i) - start) < Math.abs(numbers.get(best) - start))) {
                    best = i;
                }
            }
        }
        if (best < 0) {
            return "the quoted code is not in " + file + " at this commit";
        }
        int foundStart = numbers.get(best);
        int foundEnd = numbers.get(best + snippet.size() - 1);
        if (foundStart < start || foundEnd > end) {
            code.put("line_start", foundStart);
            code.put("line_end", foundEnd);
            corrected[0]++;
        }
        return null;
    }

    private static boolean matchesAt(List<String> body, int at, List<String> snippet) {
        for (int j = 0; j < snippet.size(); j++) {
            if (!body.get(at + j).equals(snippet.get(j))) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeCode(String line) {
        return SPACES.matcher(line).replaceAll(" ").strip();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
