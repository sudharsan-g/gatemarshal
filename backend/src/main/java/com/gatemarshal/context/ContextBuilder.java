package com.gatemarshal.context;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gathers what Claude needs to check one PR (T17): the diff and the head-commit content of the
 * changed business files, and the ledger rules of the service. Everything stays within a
 * character budget: big files are cut to the lines around their changes, and files past the
 * budget are listed by name only.
 */
@Slf4j
@Component
public class ContextBuilder {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@", Pattern.MULTILINE);
    static final int CONTEXT_LINES = 25;

    private final GitHubClient github;
    private final LedgerClient ledger;
    private final int maxDiffChars;
    private final int maxFilesChars;
    private final int maxFileChars;
    private final int smallServiceRules;
    private final int maxLedgerChars;

    public ContextBuilder(GitHubClient github, LedgerClient ledger,
            @Value("${gatemarshal.context.max-diff-chars:120000}") int maxDiffChars,
            @Value("${gatemarshal.context.max-files-chars:200000}") int maxFilesChars,
            @Value("${gatemarshal.context.max-file-chars:40000}") int maxFileChars,
            @Value("${gatemarshal.context.small-service-rules:40}") int smallServiceRules,
            @Value("${gatemarshal.context.max-ledger-chars:40000}") int maxLedgerChars) {
        this.github = github;
        this.ledger = ledger;
        this.maxDiffChars = maxDiffChars;
        this.maxFilesChars = maxFilesChars;
        this.maxFileChars = maxFileChars;
        this.smallServiceRules = smallServiceRules;
        this.maxLedgerChars = maxLedgerChars;
    }

    /**
     * @param storyText story summary, description and plan plus the PR title, used to pick ledger
     *     rules for a big service
     */
    public DriftContextDto build(RepoRefDto repo, int number, String headSha, String storyText) {
        DriftContextDto context = build(repo.getFullName() + "#" + number, repo, github.listPullRequestFiles(repo, number), headSha,
                ledger.currentRules(repo.getName(), repo.getInstallationId()), storyText);
        // The whole ledger too, to tell which of the PR's rules are new (T30).
        Optional<String> index = ledger.index(repo.getInstallationId());
        return context.toBuilder().ledgerIndex(index == null ? null : index.orElse(null)).build();
    }

    /**
     * The same from given files and ledger rules, e.g. a branch compared with its base and the
     * ledger as it was then (eval harness, T21).
     */
    public DriftContextDto build(String where, RepoRefDto repo, List<PullRequestFileDto> changed, String headSha,
            List<LedgerRuleDto> all, String storyText) {
        DriftContextDto.DriftContextDtoBuilder context = DriftContextDto.builder();
        List<PullRequestFileDto> business = new ArrayList<>();
        for (PullRequestFileDto file : changed) {
            String reason = ContextFileFilter.skipReason(file.getFilename());
            if (reason == null) {
                business.add(file);
            } else {
                context.skippedFile(file.getFilename() + " (" + reason + ")");
            }
        }

        boolean trimmed = false;
        StringBuilder diff = new StringBuilder();
        StringBuilder files = new StringBuilder();
        List<String> notShown = new ArrayList<>();
        for (PullRequestFileDto file : business) {
            String fileDiff = fileDiff(file);
            if (fileDiff.length() > maxFileChars) {
                fileDiff = fileDiff.substring(0, maxFileChars) + "\n... (diff of this file cut at " + maxFileChars + " characters)\n";
                trimmed = true;
                context.notFullyChecked(file.getFilename());
            }
            if (diff.length() + fileDiff.length() > maxDiffChars) {
                notShown.add(file.getFilename());
                if (!context.build().getNotFullyChecked().contains(file.getFilename())) {
                    context.notFullyChecked(file.getFilename());
                }
                trimmed = true;
                continue;
            }
            diff.append(fileDiff);
            context.includedFile(file.getFilename());

            if ("removed".equals(file.getStatus())) {
                continue;
            }
            Optional<String> content = github.getFileContent(repo, file.getFilename(), headSha);
            if (content.isEmpty()) {
                continue;
            }
            context.fileContent(file.getFilename(), content.get());
            String numbered = numbered(file.getFilename(), content.get());
            if (numbered.length() > maxFileChars) {
                numbered = numberedAroundChanges(file.getFilename(), content.get(), file.getPatch());
                trimmed = true;
            }
            if (files.length() + numbered.length() > maxFilesChars) {
                files.append("<file path=\"").append(file.getFilename()).append("\" omitted=\"over the size budget\"/>\n");
                trimmed = true;
            } else {
                files.append(numbered);
            }
        }
        if (!notShown.isEmpty()) {
            diff.append("\n... (diff too large: ").append(notShown.size()).append(" more changed files not shown: ")
                    .append(String.join(", ", notShown)).append(")\n");
        }

        List<LedgerRuleDto> chosen = LedgerRuleSelector.select(all, new TreeSet<>(context.build().getIncludedFiles()),
                storyText, smallServiceRules, maxLedgerChars);

        DriftContextDto built = context
                .diff(diff.toString())
                .changedFiles(files.toString())
                .ledgerRules(rulesJson(chosen))
                .ledgerStatements(chosen.stream().map(LedgerRuleDto::getStatement).toList())
                .ledgerRulesSent(chosen.size())
                .ledgerRulesTotal(all.size())
                .trimmed(trimmed)
                .build();
        log.info("Context for {}: {}", where, built.getSummary());
        return built;
    }

    private static String fileDiff(PullRequestFileDto file) {
        String oldName = file.getPreviousFilename() != null ? file.getPreviousFilename() : file.getFilename();
        StringBuilder out = new StringBuilder("diff --git a/").append(oldName).append(" b/").append(file.getFilename()).append('\n');
        out.append("--- ").append("added".equals(file.getStatus()) ? "/dev/null" : "a/" + oldName).append('\n');
        out.append("+++ ").append("removed".equals(file.getStatus()) ? "/dev/null" : "b/" + file.getFilename()).append('\n');
        if (file.getPatch() == null) {
            out.append("(GitHub shows no diff for this file: it is too large or binary)\n");
        } else {
            out.append(file.getPatch()).append('\n');
        }
        return out.toString();
    }

    /** The whole file, each line as "NNN| code". */
    static String numbered(String path, String content) {
        String[] lines = content.split("\n", -1);
        int width = Math.max(3, String.valueOf(lines.length).length());
        StringBuilder out = new StringBuilder("<file path=\"").append(path).append("\">\n");
        for (int i = 0; i < lines.length; i++) {
            if (i == lines.length - 1 && lines[i].isEmpty()) {
                break;
            }
            out.append(pad(i + 1, width)).append("| ").append(lines[i]).append('\n');
        }
        return out.append("</file>\n").toString();
    }

    /** Only the lines near the changed hunks, with a note for each gap. */
    static String numberedAroundChanges(String path, String content, String patch) {
        String[] lines = content.split("\n", -1);
        int total = lines.length > 0 && lines[lines.length - 1].isEmpty() ? lines.length - 1 : lines.length;
        boolean[] show = new boolean[total + 1];
        if (patch != null) {
            Matcher m = HUNK.matcher(patch);
            while (m.find()) {
                int start = Integer.parseInt(m.group(1));
                int count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
                for (int line = Math.max(1, start - CONTEXT_LINES); line <= Math.min(total, start + count + CONTEXT_LINES); line++) {
                    show[line] = true;
                }
            }
        }
        int width = Math.max(3, String.valueOf(total).length());
        StringBuilder out = new StringBuilder("<file path=\"").append(path).append("\" partial=\"lines near the changes\">\n");
        int hiddenFrom = 0;
        for (int line = 1; line <= total; line++) {
            if (show[line]) {
                if (hiddenFrom > 0) {
                    out.append("... (lines ").append(hiddenFrom).append('-').append(line - 1).append(" not shown)\n");
                    hiddenFrom = 0;
                }
                out.append(pad(line, width)).append("| ").append(lines[line - 1]).append('\n');
            } else if (hiddenFrom == 0) {
                hiddenFrom = line;
            }
        }
        if (hiddenFrom > 0) {
            out.append("... (lines ").append(hiddenFrom).append('-').append(total).append(" not shown)\n");
        }
        return out.append("</file>\n").toString();
    }

    private static String pad(int number, int width) {
        String n = String.valueOf(number);
        return " ".repeat(Math.max(0, width - n.length())) + n;
    }

    private static String rulesJson(List<LedgerRuleDto> rules) {
        if (rules.isEmpty()) {
            return "[]";
        }
        ArrayNode array = JSON.createArrayNode();
        for (LedgerRuleDto rule : rules) {
            ObjectNode node = array.addObject();
            node.put("key", rule.getKey());
            node.put("statement", rule.getStatement());
            node.put("story_key", rule.getStoryKey());
            node.put("service", rule.getService());
            if (rule.getServices().size() > 1) {
                ArrayNode services = node.putArray("services");
                rule.getServices().forEach(services::add);
            }
            if (rule.getCodeFile() != null) {
                node.put("file", rule.getCodeFile());
            }
        }
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(array);
    }
}
