package com.gatemarshal.eval;

import java.util.List;

import com.gatemarshal.drift.DriftResult;

/** Compares one guarded drift result with what its case expects. */
public final class EvalScorer {

    private EvalScorer() {
    }

    public static CaseScoreDto score(EvalCase c, DriftResult result, long millis) {
        CaseScoreDto.CaseScoreDtoBuilder score = CaseScoreDto.builder()
                .caseId(c.getId())
                .story(c.getStory())
                .verdict(result.getVerdict())
                .expectedVerdicts(c.getExpectedVerdicts())
                .verdictRight(c.getExpectedVerdicts().contains(result.getVerdict()))
                .unverified(result.getUnverifiedDrifts().size())
                .millis(millis)
                .summary(result.getSummary());
        List<DriftResult.Drift> drifts = result.getDrifts();
        for (DriftExpectation expected : c.getExpectedDrifts()) {
            if (drifts.stream().anyMatch(expected::matches)) {
                score.caught(expected.getId());
            } else {
                score.missed(expected.getId());
            }
        }
        for (DriftResult.Drift drift : drifts) {
            boolean expected = c.getExpectedDrifts().stream().anyMatch(e -> e.matches(drift));
            boolean allowed = c.getAllowedDrifts().stream().anyMatch(e -> e.matches(drift));
            if (allowed && !expected) {
                score.allowedFound(drift.getTitle());
            } else if (!expected) {
                score.falseAlarm(drift.getTitle());
            }
        }
        return score.build();
    }

    public static CaseScoreDto failed(EvalCase c, String error, long millis) {
        return CaseScoreDto.builder()
                .caseId(c.getId())
                .story(c.getStory())
                .expectedVerdicts(c.getExpectedVerdicts())
                .missed(c.getExpectedDrifts().stream().map(DriftExpectation::getId).toList())
                .millis(millis)
                .error(error)
                .build();
    }
}
