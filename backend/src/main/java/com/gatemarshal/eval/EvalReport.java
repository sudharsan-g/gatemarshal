package com.gatemarshal.eval;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The eval run as Markdown for people and JSON for comparing runs. */
public final class EvalReport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private EvalReport() {
    }

    public static String markdown(EvalRunDto run) {
        StringBuilder md = new StringBuilder();
        md.append("# GateMarshal eval, ").append(WHEN.format(run.getStartedAt())).append("\n\n");
        md.append("Engine: ").append(run.getEngine()).append("\n\n");
        md.append("**").append(run.getSummary()).append("**\n\n");
        md.append("A case passes when the verdict is one it expects, every expected drift is caught and nothing else ")
                .append("is reported. Unverified findings were dropped by the guardrail and never block.\n\n");
        md.append("| Case | Result | Verdict | Expected | Caught | Missed | False alarms | Time |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        for (CaseScoreDto s : run.getScores()) {
            md.append("| ").append(s.getCaseId())
                    .append(" | ").append(s.getError() != null ? "⚠️ error" : s.isPassed() ? "✅ pass" : "❌ fail")
                    .append(" | ").append(s.getVerdict() == null ? "—" : s.getVerdict())
                    .append(" | ").append(String.join(" or ", s.getExpectedVerdicts()))
                    .append(" | ").append(list(s.getCaught()))
                    .append(" | ").append(list(s.getMissed()))
                    .append(" | ").append(s.getFalseAlarms().size())
                    .append(" | ").append(s.getMillis() / 1000).append(" s |\n");
        }
        boolean header = false;
        for (CaseScoreDto s : run.getScores()) {
            if (s.isPassed() && s.getAllowedFound().isEmpty() && s.getUnverified() == 0) {
                continue;
            }
            if (!header) {
                md.append("\n## Details\n");
                header = true;
            }
            md.append("\n### ").append(s.getCaseId()).append(" (").append(s.getStory()).append(")\n\n");
            if (s.getError() != null) {
                md.append("- Could not run: ").append(s.getError()).append('\n');
                continue;
            }
            if (s.getSummary() != null) {
                md.append("- Claude: ").append(s.getSummary()).append('\n');
            }
            if (!s.isVerdictRight()) {
                md.append("- Verdict `").append(s.getVerdict()).append("`, expected ")
                        .append(String.join(" or ", s.getExpectedVerdicts())).append('\n');
            }
            s.getMissed().forEach(m -> md.append("- Missed: ").append(m).append('\n'));
            s.getFalseAlarms().forEach(f -> md.append("- False alarm: ").append(f).append('\n'));
            s.getAllowedFound().forEach(a -> md.append("- Allowed (not counted): ").append(a).append('\n'));
            if (s.getUnverified() > 0) {
                md.append("- Unverified, not counted: ").append(s.getUnverified()).append('\n');
            }
        }
        return md.toString();
    }

    public static String json(EvalRunDto run) {
        ObjectNode root = JSON.createObjectNode();
        root.put("started_at", run.getStartedAt().toString());
        root.put("engine", run.getEngine());
        root.put("summary", run.getSummary());
        ObjectNode totals = root.putObject("totals");
        totals.put("cases", run.getScores().size());
        totals.put("passed", run.getPassed());
        totals.put("verdicts_right", run.getVerdictsRight());
        totals.put("drifts_caught", run.getDriftsCaught());
        totals.put("drifts_expected", run.getDriftsExpected());
        totals.put("false_alarms", run.getFalseAlarms());
        totals.put("unverified", run.getUnverified());
        totals.put("errors", run.getErrors());
        ArrayNode cases = root.putArray("cases");
        for (CaseScoreDto s : run.getScores()) {
            ObjectNode c = cases.addObject();
            c.put("id", s.getCaseId());
            c.put("story", s.getStory());
            c.put("passed", s.isPassed());
            c.put("verdict", s.getVerdict());
            c.put("verdict_right", s.isVerdictRight());
            strings(c.putArray("caught"), s.getCaught());
            strings(c.putArray("missed"), s.getMissed());
            strings(c.putArray("false_alarms"), s.getFalseAlarms());
            strings(c.putArray("allowed_found"), s.getAllowedFound());
            c.put("unverified", s.getUnverified());
            c.put("millis", s.getMillis());
            c.put("error", s.getError());
            c.put("summary", s.getSummary());
        }
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n";
    }

    private static void strings(ArrayNode array, List<String> values) {
        values.forEach(array::add);
    }

    private static String list(List<String> values) {
        return values.isEmpty() ? "—" : String.join(", ", values);
    }
}
