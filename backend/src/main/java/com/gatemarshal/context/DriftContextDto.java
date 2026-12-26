package com.gatemarshal.context;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** What the context builder (T17) gathered for one PR: the parts of the prompt that come from GitHub and the ledger. */
@Value
@Builder
public class DriftContextDto {
    /** Unified diff of the business files, within budget. */
    String diff;
    /** Head-commit content of the business files, lines prefixed "NNN| ", within budget. */
    String changedFiles;
    /** JSON array of the selected ledger rules: [{key, statement, story_key}]. */
    String ledgerRules;
    /** Changed files that were included. */
    @Singular
    List<String> includedFiles;
    /** "path (reason)" for each changed file that was left out. */
    @Singular
    List<String> skippedFiles;
    int ledgerRulesSent;
    int ledgerRulesTotal;
    /** True when a diff or file was cut to fit the budget. */
    boolean trimmed;

    /** One line for the log. */
    public String getSummary() {
        return String.format("%d files (%d skipped), diff %,d chars, files %,d chars, ledger rules %d of %d%s",
                includedFiles.size(), skippedFiles.size(), diff.length(), changedFiles.length(), ledgerRulesSent,
                ledgerRulesTotal, trimmed ? ", trimmed to fit" : "");
    }
}
