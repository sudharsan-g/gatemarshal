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

    public String getSummary() {
        return String.format("%d/%d cases passed · verdicts %d/%d · drifts caught %d/%d · false alarms %d · unverified %d%s",
                getPassed(), scores.size(), getVerdictsRight(), scores.size(), getDriftsCaught(), getDriftsExpected(),
                getFalseAlarms(), getUnverified(), getErrors() == 0 ? "" : " · errors " + getErrors());
    }
}
