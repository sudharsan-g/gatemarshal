package com.gatemarshal.drift;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.gatemarshal.github.dto.CheckRunActionDto;
import com.gatemarshal.github.dto.CheckRunConclusion;
import com.gatemarshal.github.dto.CheckRunRequestDto;
import com.gatemarshal.github.dto.CheckRunStatus;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.story.NoStoryCheck;

/**
 * Turns a drift-check result into what people see: the GateMarshal check run (pass/fail plus a
 * short summary) and one PR comment with the evidence, i.e. the story sentence next to the code.
 */
public final class DriftReport {

    private DriftReport() {
    }

    /** no_drift passes; drift and needs_clarification fail (block the merge); no_story is neutral. */
    public static CheckRunConclusion conclusion(DriftResult result) {
        return switch (result.getVerdict() == null ? "" : result.getVerdict()) {
            case DriftResult.NO_DRIFT -> CheckRunConclusion.SUCCESS;
            case DriftResult.DRIFT, DriftResult.NEEDS_CLARIFICATION -> CheckRunConclusion.FAILURE;
            default -> CheckRunConclusion.NEUTRAL;
        };
    }

    /**
     * Like {@link #conclusion(DriftResult)}, but a drift check whose drifts are all accepted passes,
     * and a passing check fails while a new rule waits for a reviewer's confirm or drop (T30).
     */
    public static CheckRunConclusion conclusion(DriftResult result, Context ctx) {
        CheckRunConclusion base = allAccepted(result, ctx) ? CheckRunConclusion.SUCCESS : conclusion(result);
        return base == CheckRunConclusion.SUCCESS && !ctx.pendingRules().isEmpty() ? CheckRunConclusion.FAILURE : base;
    }

    /** Like {@link #title(DriftResult, String)}, plus how many drifts are accepted and new rules wait. */
    public static String title(DriftResult result, Context ctx) {
        String title = title(result, ctx.getStoryKey());
        int accepted = acceptedCount(result, ctx);
        if (accepted > 0) {
            title += accepted == result.getDrifts().size() ? ", all accepted" : ", " + accepted + " accepted";
        }
        int pending = ctx.pendingRules().size();
        if (pending > 0 && conclusion(result) != CheckRunConclusion.NEUTRAL) {
            title += pending == 1 ? ", 1 new rule to confirm" : ", " + pending + " new rules to confirm";
        }
        return title;
    }

    public static String title(DriftResult result, String storyKey) {
        int drifts = result.getDrifts().size();
        return switch (result.getVerdict() == null ? "" : result.getVerdict()) {
            case DriftResult.NO_DRIFT -> "Matches " + storyKey;
            case DriftResult.DRIFT -> drifts + (drifts == 1 ? " drift from " : " drifts from ") + storyKey;
            case DriftResult.NEEDS_CLARIFICATION -> storyKey + " needs clarification"
                    + (drifts == 0 ? "" : drifts == 1 ? ", 1 drift" : ", " + drifts + " drifts");
            case DriftResult.UNVERIFIED -> "Could not verify the drifts from " + storyKey;
            default -> "Could not check against " + storyKey;
        };
    }

    /** The completed check run (no name or head SHA: it updates the in-progress run). */
    public static CheckRunRequestDto checkRun(DriftResult result, Context ctx) {
        StringBuilder summary = new StringBuilder();
        summary.append(nullToEmpty(result.getSummary())).append("\n\n");
        int number = 1;
        for (DriftResult.Drift drift : result.getDrifts()) {
            summary.append("- **").append(typeLabel(drift.getType())).append(":** ").append(nullToEmpty(drift.getTitle()));
            DriftResult.CodeRef code = drift.getCodeRef();
            if (code != null) {
                summary.append(" ([").append(location(code)).append("](").append(link(ctx, code)).append("))");
            }
            ctx.originOf(drift.getRuleKey()).ifPresent(o -> summary.append(o.getEpicKey() == null ? " · breaks " : " · conflicts with sibling ")
                    .append(o.getStoryKey()).append("'s ledger rule `").append(o.getRuleKey()).append('`'));
            ctx.acceptanceOf(number++).ifPresent(a -> summary.append(" · accepted by @").append(a.getBy())
                    .append(earlierCommit(a, ctx)));
            summary.append('\n');
        }
        if (!result.getDrifts().isEmpty()) {
            summary.append('\n');
        }
        if (!result.getUnverifiedDrifts().isEmpty()) {
            int n = result.getUnverifiedDrifts().size();
            summary.append(n).append(n == 1 ? " possible drift was" : " possible drifts were")
                    .append(" left out: GateMarshal could not verify the evidence.\n\n");
        }
        if (result.isVagueStory()) {
            summary.append("The story is too vague to check fully: ").append(nullToEmpty(result.getVagueReason())).append("\n\n");
        }
        summary.append("Details are in the GateMarshal comment on the PR.");
        if (ctx.getAmbiguousNote() != null) {
            summary.append("\n\n").append(ctx.getAmbiguousNote());
        }
        if (ctx.getContextNote() != null) {
            summary.append("\n\n").append(ctx.getContextNote());
        }
        if (hasOpenDrifts(result, ctx)) {
            summary.append("\n\n").append(HOW_TO_ACCEPT);
        }
        if (!ctx.getNewRules().isEmpty()) {
            summary.append("\n\n**New rules for the ledger:**\n");
            for (DriftResult.Rule rule : ctx.getNewRules()) {
                summary.append("- `").append(rule.getKey()).append("`: ").append(decisionLabel(ctx, rule)).append('\n');
            }
            if (!ctx.pendingRules().isEmpty()) {
                summary.append('\n').append(HOW_TO_CONFIRM);
            }
        }
        summary.append("\n\n_Result from ").append(ctx.getCheckerDescription()).append("._");

        CheckRunRequestDto.CheckRunRequestDtoBuilder run = CheckRunRequestDto.builder()
                .status(CheckRunStatus.COMPLETED)
                .conclusion(conclusion(result, ctx))
                .title(title(result, ctx))
                .summary(summary.toString());
        if (hasOpenDrifts(result, ctx)) {
            run.action(ACCEPT_BUTTON);
        }
        return run.build();
    }

    /** The PR comment: drifts with story quote and code, questions for a vague story, then matches. */
    public static String comment(DriftResult result, Context ctx) {
        StringBuilder md = new StringBuilder();
        String icon = switch (conclusion(result, ctx)) {
            case SUCCESS -> "✅";
            case FAILURE -> "❌";
            default -> "⚪";
        };
        md.append("## ").append(icon).append(" GateMarshal: ").append(title(result, ctx)).append("\n\n");
        String storyTitle = result.getStoryTitle();
        md.append("**Story:** ").append(ctx.getStoryKey()).append(storyTitle == null ? "" : " " + storyTitle)
                .append(" · **Commit:** `").append(shortSha(ctx.getHeadSha())).append("`\n\n");
        md.append(nullToEmpty(result.getSummary())).append("\n");

        List<DriftResult.Drift> drifts = result.getDrifts();
        if (!drifts.isEmpty()) {
            md.append("\n### Drifts\n");
            int n = 1;
            for (DriftResult.Drift drift : drifts) {
                int number = n++;
                md.append("\n#### ").append(number).append(". ").append(nullToEmpty(drift.getTitle())).append('\n');
                ctx.acceptanceOf(number).ifPresent(a -> md.append("\n✅ **Accepted** by @").append(a.getBy())
                        .append(earlierCommit(a, ctx)).append(": ").append(nullToEmpty(a.getReason())).append("\n\n"));
                md.append("_").append(typeLabel(drift.getType()));
                if (drift.getConfidence() != null) {
                    md.append(" · ").append(drift.getConfidence()).append(" confidence");
                }
                md.append("_\n\n");
                if (drift.getStoryQuote() != null) {
                    md.append("**Story says:**\n").append(quote(drift.getStoryQuote())).append('\n');
                } else {
                    md.append("**Story says:** nothing about this.\n\n");
                }
                ctx.originOf(drift.getRuleKey()).ifPresent(o -> md.append("**Ledger rule:** `").append(o.getRuleKey())
                        .append("`, set by ").append(o.getStoryKey())
                        .append(o.getEpicKey() == null ? "" : " (a sibling story in epic " + o.getEpicKey() + ")")
                        .append(o.getSprint() == null ? "" : " in sprint " + o.getSprint()).append(" and still current:\n")
                        .append(quote(nullToEmpty(o.getStatement()))).append('\n'));
                appendCode(md, ctx, drift.getCodeRef(), "Code does");
                md.append(nullToEmpty(drift.getExplanation())).append('\n');
            }
            if (hasOpenDrifts(result, ctx)) {
                md.append("\n").append(HOW_TO_ACCEPT).append('\n');
            }
        }

        List<DriftResult.Unverified> unverified = result.getUnverifiedDrifts();
        if (!unverified.isEmpty()) {
            md.append("\n<details>\n<summary>Not counted: GateMarshal could not verify ").append(unverified.size())
                    .append(unverified.size() == 1 ? " finding" : " findings").append("</summary>\n\n");
            for (DriftResult.Unverified drift : unverified) {
                md.append("- **").append(nullToEmpty(drift.getTitle())).append("** (").append(typeLabel(drift.getType()))
                        .append("): ").append(nullToEmpty(drift.getReason())).append(".\n");
            }
            md.append("\nThese do not block the merge. Claude's quote or code did not match the story or this commit.\n</details>\n");
        }

        if (result.isVagueStory() || !result.getClarifyingQuestions().isEmpty()) {
            md.append("\n### Questions for the story owner\n\n");
            if (result.getVagueReason() != null) {
                md.append(result.getVagueReason()).append("\n\n");
            }
            for (String q : result.getClarifyingQuestions()) {
                md.append("- ").append(q).append('\n');
            }
        }

        List<DriftResult.Match> matches = result.getMatches();
        if (!matches.isEmpty()) {
            md.append("\n<details>\n<summary>What matches the story (").append(matches.size()).append(")</summary>\n\n");
            for (DriftResult.Match match : matches) {
                md.append(quote(nullToEmpty(match.getStoryQuote())));
                DriftResult.CodeRef code = match.getCodeRef();
                if (code != null) {
                    md.append("→ [").append(location(code)).append("](").append(link(ctx, code)).append(") ");
                }
                md.append(nullToEmpty(match.getExplanation())).append("\n\n");
            }
            md.append("</details>\n");
        }

        if (!ctx.getNewRules().isEmpty()) {
            md.append("\n### New rules for the ledger\n\n");
            md.append("The ledger doesn't have these rules yet. Each needs a reviewer's confirm or drop before the PR can merge; ")
                    .append("they are recorded when it merges.\n\n");
            for (DriftResult.Rule rule : ctx.getNewRules()) {
                Optional<DriftCheckState.RuleDecision> d = ctx.decisionOf(rule.getKey());
                String statement = d.map(DriftCheckState.RuleDecision::getStatement).orElse(null);
                md.append("- `").append(rule.getKey()).append("`: ").append(statement == null ? nullToEmpty(rule.getStatement()) : statement);
                DriftResult.CodeRef code = rule.getCodeRef();
                if (code != null) {
                    md.append(" ([").append(location(code)).append("](").append(link(ctx, code)).append("))");
                }
                md.append("\n  ").append(decisionLabel(ctx, rule)).append('\n');
            }
            if (!ctx.pendingRules().isEmpty()) {
                md.append('\n').append(HOW_TO_CONFIRM).append('\n');
            }
        }

        if (result.getReleaseNote() != null) {
            md.append("\n**Release note:** ").append(result.getReleaseNote()).append('\n');
        }
        if (ctx.getContextNote() != null) {
            md.append("\n> [!NOTE]\n> ").append(ctx.getContextNote()).append('\n');
        }
        md.append("\n<sub>").append(ctx.getAmbiguousNote() == null ? "" : ctx.getAmbiguousNote() + " · ")
                .append("Result from ").append(ctx.getCheckerDescription())
                .append(". This comment is updated on every push.</sub>\n");
        return md.toString();
    }

    private static void appendCode(StringBuilder md, Context ctx, DriftResult.CodeRef code, String label) {
        if (code == null) {
            md.append("**").append(label).append(":** nothing, this is missing from the code.\n\n");
            return;
        }
        md.append("**").append(label).append(":** [").append(location(code)).append("](").append(link(ctx, code)).append(")\n");
        if (code.getSnippet() != null) {
            String fence = code.getSnippet().contains("```") ? "~~~" : "```";
            md.append(fence).append(language(code.getFile())).append('\n').append(code.getSnippet()).append('\n').append(fence).append("\n\n");
        }
    }

    static String typeLabel(String type) {
        if (type == null) {
            return "Drift";
        }
        return switch (type) {
            case "extra" -> "Extra (not in the story)";
            case "missing" -> "Missing (story asks, code doesn't do)";
            case "changed" -> "Changed (code does it differently)";
            default -> type;
        };
    }

    static String location(DriftResult.CodeRef code) {
        String file = code.getFile() == null ? "?" : code.getFile();
        String name = file.substring(file.lastIndexOf('/') + 1);
        return code.getLineEnd() > code.getLineStart()
                ? name + ":" + code.getLineStart() + "-" + code.getLineEnd()
                : name + ":" + code.getLineStart();
    }

    /** Permalink to the lines at the checked commit, so the link stays right after new pushes. */
    static String link(Context ctx, DriftResult.CodeRef code) {
        String lines = code.getLineEnd() > code.getLineStart()
                ? "#L" + code.getLineStart() + "-L" + code.getLineEnd()
                : "#L" + code.getLineStart();
        return "https://github.com/" + ctx.getRepo().getFullName() + "/blob/" + ctx.getHeadSha() + "/" + code.getFile() + lines;
    }

    private static String language(String file) {
        if (file == null || !file.contains(".")) {
            return "";
        }
        String ext = file.substring(file.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "kt" -> "kotlin";
            case "ts", "tsx" -> "typescript";
            case "js", "jsx" -> "javascript";
            case "py" -> "python";
            case "yml" -> "yaml";
            default -> ext;
        };
    }

    static final String HOW_TO_ACCEPT = "**To accept a drift**, a reviewer listed in `.gatemarshal.yml` comments "
            + "`/gatemarshal accept <drift number> <reason>`. The PR author can't accept their own drifts; "
            + "otherwise fix the code and push.";

    static final String HOW_TO_CONFIRM = "**To confirm new rules**, a reviewer listed in `.gatemarshal.yml` comments "
            + "`/gatemarshal confirm all`, `/gatemarshal confirm <rule key>` (add `as <rule in your words>` to reword it) "
            + "or `/gatemarshal drop <rule key> <reason>`.";

    private static String decisionLabel(Context ctx, DriftResult.Rule rule) {
        return ctx.decisionOf(rule.getKey()).map(d -> d.isDropped()
                ? "❌ dropped by @" + d.getBy() + ": " + nullToEmpty(d.getReason())
                : "✅ confirmed by @" + d.getBy() + (d.getStatement() == null ? "" : ", reworded"))
                .orElse("⏳ waiting for a confirm or drop");
    }

    static final CheckRunActionDto ACCEPT_BUTTON = CheckRunActionDto.builder()
            .label("Accept drift").description("Shows how to accept, with a reason").identifier("accept").build();

    private static int acceptedCount(DriftResult result, Context ctx) {
        if (!DriftResult.DRIFT.equals(result.getVerdict())) {
            return 0;
        }
        int count = 0;
        for (int n = 1; n <= result.getDrifts().size(); n++) {
            if (ctx.acceptanceOf(n).isPresent()) {
                count++;
            }
        }
        return count;
    }

    private static boolean allAccepted(DriftResult result, Context ctx) {
        return DriftResult.DRIFT.equals(result.getVerdict()) && !result.getDrifts().isEmpty()
                && acceptedCount(result, ctx) == result.getDrifts().size();
    }

    private static boolean hasOpenDrifts(DriftResult result, Context ctx) {
        return DriftResult.DRIFT.equals(result.getVerdict()) && acceptedCount(result, ctx) < result.getDrifts().size();
    }

    /** The links and labels for a stored check. */
    public static Context context(DriftCheckState state, RepoRefDto repo, int pullRequestNumber) {
        return Context.builder().repo(repo).pullRequestNumber(pullRequestNumber).headSha(state.getHeadSha())
                .storyKey(state.getStoryKey()).checkerDescription(state.getCheckerDescription())
                .ambiguousNote(state.getAmbiguousNote()).contextNote(state.getContextNote())
                .acceptances(state.getAcceptances())
                .newRules(state.getNewRules().stream().flatMap(k -> state.rule(k).stream()).toList())
                .ruleDecisions(state.getRuleDecisions()).ledgerOrigins(state.getLedgerOrigins()).build();
    }

    /** The check run for a stored check, with its acceptances. */
    public static CheckRunRequestDto checkRun(DriftCheckState state, RepoRefDto repo, int pullRequestNumber) {
        return checkRun(state.getResult(), context(state, repo, pullRequestNumber));
    }

    /** The PR comment for a stored check; {@link DriftStateCodec} adds the hidden state block. */
    public static String comment(DriftCheckState state, RepoRefDto repo, int pullRequestNumber) {
        return comment(state.getResult(), context(state, repo, pullRequestNumber));
    }

    /** " on `abc1234`" for an accept made on an earlier commit and carried over, else empty. */
    private static String earlierCommit(DriftCheckState.Acceptance a, Context ctx) {
        return a.getCommit() == null || a.getCommit().equals(ctx.getHeadSha()) ? "" : " on `" + shortSha(a.getCommit()) + "`";
    }

    private static String quote(String text) {
        return "> " + text.replace("\n", "\n> ") + "\n\n";
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Where the result applies, used for links and labels. */
    @lombok.Value
    @lombok.Builder(toBuilder = true)
    public static class Context {
        RepoRefDto repo;
        int pullRequestNumber;
        String headSha;
        String storyKey;
        String checkerDescription;
        /** Set when the title held several story keys, e.g. "Several story keys found (...); checked PAY-118." */
        String ambiguousNote;
        /** Set when part of a big PR was not sent to Claude (T42). */
        String contextNote;
        @lombok.Singular
        java.util.List<DriftCheckState.Acceptance> acceptances;

        /** The PR's rules that are new to the ledger (T30). */
        @lombok.Singular
        java.util.List<DriftResult.Rule> newRules;
        @lombok.Singular
        java.util.List<DriftCheckState.RuleDecision> ruleDecisions;
        /** Earlier stories whose ledger rules the drifts break (T28). */
        @lombok.Singular
        java.util.List<DriftCheckState.LedgerOrigin> ledgerOrigins;

        public java.util.Optional<DriftCheckState.LedgerOrigin> originOf(String ruleKey) {
            return ruleKey == null ? java.util.Optional.empty()
                    : ledgerOrigins.stream().filter(o -> ruleKey.equals(o.getRuleKey())).findFirst();
        }

        public java.util.Optional<DriftCheckState.Acceptance> acceptanceOf(int driftNumber) {
            return acceptances.stream().filter(a -> a.getDrift() == driftNumber).findFirst();
        }

        public java.util.Optional<DriftCheckState.RuleDecision> decisionOf(String ruleKey) {
            return ruleDecisions.stream().filter(d -> d.getKey().equals(ruleKey)).findFirst();
        }

        public java.util.List<String> pendingRules() {
            return newRules.stream().map(DriftResult.Rule::getKey).filter(k -> decisionOf(k).isEmpty()).toList();
        }
    }

    /** Name of the check on the PR; the same check carries the no-story result. */
    public static final String CHECK_NAME = NoStoryCheck.CHECK_NAME;
}
