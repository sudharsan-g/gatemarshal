package com.gatemarshal.eval;

import java.time.Instant;
import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** One run of the eval over its cases. */
@Value
@Builder
public class EvalRunDto {
    Instant startedAt;
    /** The drift engine, e.g. "Claude via Claude Code (claude-opus-5-6)". */
    String engine;
    /** How many times each case was run (T43); 1 unless GATEMARSHAL_EVAL_ROUNDS is set. */
    int rounds;
    @Singular
    List<CaseScoreDto> scores;

    public long getPassed() {
        return scores.stream().filter(CaseScoreDto::isPassed).count();
    }

    public long getVerdictsRight() {
        return scores.stream().filter(CaseScoreDto::isVerdictRight).count();
    }

    public int getDriftsCaught() {
        return scores.stream().mapToInt(s -> s.getCaught().size()).sum();
    }

    public int getDriftsExpected() {
        return scores.stream().mapToInt(s -> s.getCaught().size() + s.getMissed().size()).sum();
    }

    public int getFalseAlarms() {
        return scores.stream().mapToInt(s -> s.getFalseAlarms().size()).sum();
    }

    public int getUnverified() {
        return scores.stream().mapToInt(CaseScoreDto::getUnverified).sum();
    }

    public long getErrors() {
        return scores.stream().filter(s -> s.getError() != null).count();
    }

    /**
     * Cases whose outcome differed between rounds: pass or fail, verdict, the drifts caught or
     * missed, or the number of other findings (T43). Empty for a single round.
     */
    public List<String> getUnstableCases() {
        java.util.Map<String, java.util.Set<String>> outcomes = new java.util.LinkedHashMap<>();
        for (CaseScoreDto s : scores) {
            outcomes.computeIfAbsent(s.getCaseId(), k -> new java.util.HashSet<>()).add(outcome(s));
        }
        return outcomes.entrySet().stream().filter(e -> e.getValue().size() > 1).map(java.util.Map.Entry::getKey).toList();
    }

    /** Cases that passed in every round. */
    public long getStablePasses() {
        java.util.Map<String, Boolean> all = new java.util.LinkedHashMap<>();
        for (CaseScoreDto s : scores) {
            all.merge(s.getCaseId(), s.isPassed(), Boolean::logicalAnd);
        }
        return all.values().stream().filter(Boolean::booleanValue).count();
    }

    public long getCaseCount() {
        return scores.stream().map(CaseScoreDto::getCaseId).distinct().count();
    }

    static String outcome(CaseScoreDto s) {
        return s.isPassed() + "|" + s.getVerdict() + "|" + new java.util.TreeSet<>(s.getCaught()) + "|"
                + new java.util.TreeSet<>(s.getMissed()) + "|" + s.getFalseAlarms().size() + "|" + s.getAllowedFound().size();
    }

    public String getSummary() {
        return String.format("%d/%d cases passed · verdicts %d/%d · drifts caught %d/%d · false alarms %d · unverified %d%s",
                getPassed(), scores.size(), getVerdictsRight(), scores.size(), getDriftsCaught(), getDriftsExpected(),
                getFalseAlarms(), getUnverified(), getErrors() == 0 ? "" : " · errors " + getErrors())
                + (rounds <= 1 ? "" : String.format(" · %d rounds: %d/%d cases passed every time, unstable %s", rounds,
                        getStablePasses(), getCaseCount(), getUnstableCases().isEmpty() ? "none" : String.join(", ", getUnstableCases())));
    }
}
