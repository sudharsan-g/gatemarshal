package com.gatemarshal.context;

import java.util.List;
import java.util.Map;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** What the context builder (T17) gathered for one PR: the parts of the prompt that come from GitHub and the ledger. */
@Value
@Builder(toBuilder = true)
public class DriftContextDto {
    /** Unified diff of the business files, within budget. */
    String diff;
    /** Head-commit content of the business files, lines prefixed "NNN| ", within budget. */
    String changedFiles;
    /** JSON array of the selected ledger rules: [{key, statement, story_key}]. */
    String ledgerRules;
    /** Statements of the rules sent; a drift may quote one instead of the story. */
    @Singular
    List<String> ledgerStatements;
    /** Changed files that were included. */
    @Singular
    List<String> includedFiles;
    /** "path (reason)" for each changed file that was left out. */
    @Singular
    List<String> skippedFiles;
    /** Plain head-commit content of each fetched file, by path: the guardrail (T19) checks code refs against it. */
    @Singular
    Map<String, String> fileContents;
    /** The whole ledger.json the rules came from, to tell which of the PR's rules are new (T30); null without a ledger. */
    String ledgerIndex;
    int ledgerRulesSent;
    int ledgerRulesTotal;
    /** True when a diff or file was cut to fit the budget. */
    boolean trimmed;
    /** Business files whose changes Claude did not see in full: left out of the diff, or their diff cut (T42). */
    @Singular("notFullyChecked")
    List<String> notFullyChecked;

    /**
     * A line for the reviewer when part of a big PR was not checked, or null when Claude saw every
     * business change (T42).
     */
    public String reviewerNote() {
        if (notFullyChecked == null || notFullyChecked.isEmpty()) {
            return null;
        }
        int n = notFullyChecked.size();
        List<String> shown = notFullyChecked.subList(0, Math.min(5, n));
        return "Large PR: Claude did not see all the changes in " + (n == 1 ? "1 file" : n + " files") + " ("
                + String.join(", ", shown) + (n > shown.size() ? ", ..." : "") + "), so drifts there may be missed. "
                + "Smaller PRs get a full check.";
    }

    /** One line for the log. */
    public String getSummary() {
        return String.format("%d files (%d skipped), diff %,d chars, files %,d chars, ledger rules %d of %d%s",
                includedFiles.size(), skippedFiles.size(), diff.length(), changedFiles.length(), ledgerRulesSent,
                ledgerRulesTotal, trimmed ? ", trimmed to fit" : "");
    }
}
