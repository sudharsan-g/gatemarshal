package com.gatemarshal.baseline;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.approval.AcceptCommand;
import com.gatemarshal.approval.ApprovalPolicy;
import com.gatemarshal.approval.ReviewerConfig;
import com.gatemarshal.approval.ReviewerConfigLoader;
import com.gatemarshal.audit.AuditEventDto;
import com.gatemarshal.audit.AuditEventType;
import com.gatemarshal.audit.AuditLog;
import com.gatemarshal.claude.ClaudeException;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.ledger.BaselineUpdate;
import com.gatemarshal.ledger.LedgerWriter;
import com.gatemarshal.ledger.RuleReview;

import lombok.extern.slf4j.Slf4j;

/**
 * The day-one baseline (T39). When the App is installed on a service's repo (one with a
 * {@code .gatemarshal.yml}), or a reviewer types {@code /gatemarshal baseline} on an issue, Claude
 * reads the code on the default branch; the rules go in the ledger awaiting confirmation, and an
 * issue lists them. On that issue the reviewers confirm or drop each rule with the same commands as
 * on a merged PR; drift checks use a rule once it is confirmed. The issue closes when every rule is decided.
 */
@Slf4j
@Component
public class BaselineService {

    private final GitHubClient github;
    private final BaselineReader reader;
    private final LedgerWriter ledger;
    private final ReviewerConfigLoader reviewers;
    private final AuditLog audit;
    private final Clock clock;
    private final boolean onInstall;

    public BaselineService(GitHubClient github, BaselineReader reader, LedgerWriter ledger, ReviewerConfigLoader reviewers,
            AuditLog audit, Clock clock, @Value("${gatemarshal.baseline.on-install:true}") boolean onInstall) {
        this.github = github;
        this.reader = reader;
        this.ledger = ledger;
        this.reviewers = reviewers;
        this.audit = audit;
        this.clock = clock;
        this.onInstall = onInstall;
    }

    /** The App was installed on these repos: read each service that has a .gatemarshal.yml. */
    public void onRepositoriesInstalled(List<RepoRefDto> repos) {
        if (!onInstall) {
            log.info("Installed on {}: the baseline on install is off (GATEMARSHAL_BASELINE_ON_INSTALL)", names(repos));
            return;
        }
        for (RepoRefDto repo : repos) {
            try {
                String branch = github.getDefaultBranch(repo);
                if (github.getFileContent(repo, ReviewerConfig.FILE, branch).isEmpty()) {
                    log.info("Installed on {}: no {} on {}, so it is not read as a service", repo.getFullName(),
                            ReviewerConfig.FILE, branch);
                    continue;
                }
                read(repo, branch, null, null);
            } catch (RuntimeException e) {
                log.warn("Baseline for {} failed: {}", repo.getFullName(), e.getMessage(), e);
            }
        }
    }

    /** {@code /gatemarshal ...} on an issue: a baseline, a confirm or a drop. Each line runs on its own. */
    public void onIssueCommand(PullRequestCommentEventDto e) {
        for (String text : AcceptCommand.split(e.getBody())) {
            try {
                onOneCommand(e, AcceptCommand.parse(text));
            } catch (RuntimeException ex) {
                log.warn("{}#{}: command failed: {}", e.getRepo().getFullName(), e.getPullRequestNumber(), ex.getMessage(), ex);
                reply(e.getRepo(), e.getPullRequestNumber(), "@" + e.getCommenter().getLogin()
                        + ", GateMarshal could not finish that just now (" + ex.getMessage() + "). Try again in a minute.");
            }
        }
    }

    private void onOneCommand(PullRequestCommentEventDto e, AcceptCommand command) {
        RepoRefDto repo = e.getRepo();
        int number = e.getPullRequestNumber();
        String who = e.getCommenter().getLogin();
        AcceptCommand.Kind kind = command.getKind();
        if (kind == AcceptCommand.Kind.HELP || kind == AcceptCommand.Kind.UNKNOWN || kind == AcceptCommand.Kind.ACCEPT) {
            String lead = kind == AcceptCommand.Kind.ACCEPT ? "drifts are accepted on PRs, not issues. "
                    : kind == AcceptCommand.Kind.UNKNOWN ? "GateMarshal doesn't know `/gatemarshal "
                            + (command.getWord() == null ? "" : command.getWord()) + "`. " : "";
            reply(repo, number, "@" + who + ", " + lead + "On an issue, GateMarshal reads a service's baseline and takes "
                    + "the tech lead's decisions on its rules:\n\n" + AcceptCommand.baselineUsage());
            return;
        }
        String branch = github.getDefaultBranch(repo);
        Optional<String> refused = ApprovalPolicy.refusal(e.getCommenter(), null, reviewers.load(repo, branch));
        if (refused.isPresent()) {
            reply(repo, number, refused.get().replace("accept drifts", "decide the baseline"));
            audit.record(event(AuditEventType.APPROVAL_REFUSED, repo, number, who).outcome("refused")
                    .summary("/gatemarshal " + command.getWord() + " on an issue refused").reason(refused.get()).build());
            return;
        }
        if (kind == AcceptCommand.Kind.BASELINE) {
            read(repo, branch, number, who);
            return;
        }
        if (!ledger.isConfigured()) {
            reply(repo, number, "@" + who + ", GateMarshal has no ledger set up (LEDGER_REPO), so there are no rules to confirm.");
            return;
        }
        boolean drop = kind == AcceptCommand.Kind.DROP;
        String url = github.getIssueUrl(repo, number);
        String answer = ledger.reviewRules(repo, number, RuleReview.Request.builder().pullRequestUrl(url).drop(drop)
                .ruleKeys(command.getRuleKeys()).allRules(command.isAllRules()).statement(command.getStatement())
                .reason(command.getReason()).by(who).on(LocalDate.now(clock)).build());
        reply(repo, number, answer);
        boolean done = answer.startsWith("Recorded in the ledger");
        if (done) {
            audit.record(event(drop ? AuditEventType.RULE_DROPPED : AuditEventType.RULE_CONFIRMED, repo, number, who)
                    .outcome(drop ? "dropped" : "confirmed")
                    .summary((command.isAllRules() ? "every waiting rule" : String.join(", ", command.getRuleKeys()))
                            + (drop ? " dropped" : " confirmed") + " on " + repo.getName() + "'s baseline")
                    .reason(drop ? command.getReason() : command.getStatement()).build());
            closeWhenDecided(repo, number, url);
        }
    }

    /** Reads the service and records it; {@code issue} is null on install (a new issue is opened). */
    void read(RepoRefDto repo, String branch, Integer issue, String by) {
        String service = repo.getName();
        String why = !ledger.isConfigured() ? "GateMarshal has no ledger set up (LEDGER_REPO)" : reader.whyNotClaude();
        String index = why == null ? ledger.readIndex(repo) : null;
        if (why == null) {
            why = BaselineUpdate.refusal(index, service);
        }
        if (why != null) {
            log.info("Baseline for {} not read: {}", repo.getFullName(), why);
            if (issue != null) {
                reply(repo, issue, "@" + by + ", the baseline was not read: " + lower(why));
            }
            audit.record(event(AuditEventType.BASELINE, repo, issue, by).outcome("not read").summary(service + " baseline not read")
                    .reason(why).build());
            return;
        }
        String commit = github.resolveCommit(repo, branch);
        if (issue != null) {
            reply(repo, issue, "@" + by + ", reading " + service + "'s code on `" + branch + "` at `" + commit.substring(0, 7)
                    + "` with Claude. This takes a minute or two.");
        }
        BaselineDto baseline;
        try {
            baseline = reader.read(repo, commit, BaselineUpdate.otherServices(index, service), BaselineUpdate.takenKeys(index, service));
        } catch (ClaudeException e) {
            log.warn("Baseline for {}: Claude did not answer: {}", repo.getFullName(), e.getMessage());
            if (issue != null) {
                reply(repo, issue, "Claude could not read " + service + " just now (" + e.getMessage()
                        + "). Type `/gatemarshal baseline` to try again.");
            }
            audit.record(event(AuditEventType.BASELINE, repo, issue, by).outcome("failed").summary(service + " baseline failed")
                    .reason(e.getMessage()).build());
            return;
        }
        ReviewerConfig config = reviewers.load(repo, branch);
        String body = issueBody(baseline, branch, config);
        String url;
        if (issue == null) {
            IssueCommentDto opened = github.createIssue(repo, "GateMarshal baseline: confirm " + service + "'s business rules", body);
            issue = (int) opened.getId();
            url = opened.getHtmlUrl();
        } else {
            url = github.getIssueUrl(repo, issue);
            reply(repo, issue, body);
        }
        LedgerWriter.BaselineRecorded recorded = ledger.recordBaseline(repo, BaselineUpdate.Input.builder().baseline(baseline)
                .issueUrl(url).techLeads(config.getReviewers().stream().map(r -> "@" + r).toList()).on(LocalDate.now(clock)).build());
        if (recorded.getUrl() == null) {
            String problem = recorded.getOutcome() == null ? "the ledger did not change" : recorded.getOutcome().getProblem();
            reply(repo, issue, "Not recorded in the ledger: " + lower(problem));
            audit.record(event(AuditEventType.BASELINE, repo, issue, by).outcome("not recorded").summary(service + " baseline not recorded")
                    .reason(problem).build());
            return;
        }
        List<String> kept = recorded.getOutcome().getKeptRules();
        reply(repo, issue, "Recorded in the ledger: [" + recorded.getMessage() + "](" + recorded.getUrl() + ")"
                + (kept.isEmpty() ? "" : "\n\nConfirmed earlier and kept as they are: "
                        + String.join(", ", kept.stream().map(k -> "`" + k + "`").toList()) + "."));
        log.info("Baseline for {}: {} rules awaiting confirmation on {}", repo.getFullName(), baseline.getRules().size(), url);
        audit.record(event(AuditEventType.BASELINE, repo, issue, by).outcome("recorded")
                .summary(recorded.getMessage() + " (" + recorded.getUrl() + ")").build());
    }

    /** Closes the baseline issue once no rule from it is waiting. */
    private void closeWhenDecided(RepoRefDto repo, int number, String url) {
        if (RuleReview.waitingOn(ledger.readIndex(repo), url) == 0) {
            reply(repo, number, "Every rule of this baseline is confirmed or dropped, so this issue is done. Drift checks use "
                    + "the confirmed rules from now on.");
            github.closeIssue(repo, number);
        }
    }

    /** The issue: the rules found, with their code, and how to decide them. */
    static String issueBody(BaselineDto b, String branch, ReviewerConfig config) {
        StringBuilder out = new StringBuilder();
        out.append("GateMarshal read **").append(b.getService()).append("**'s code on `").append(branch).append("` at `")
                .append(b.getCommit(), 0, 7).append("` (").append(b.getFilesRead()).append(b.getFilesRead() == 1 ? " file" : " files")
                .append(") with Claude, and found ").append(b.getRules().size()).append(b.getRules().size() == 1 ? " business rule" : " business rules")
                .append(". ").append(b.getSummary() == null ? "" : "In short: " + b.getSummary()).append("\n\n")
                .append("They are in the ledger as **awaiting confirmation**: drift checks use a rule only after a tech lead ")
                .append("confirms it here, so nothing is checked against a rule nobody agreed to.\n\n");
        if (!b.getRules().isEmpty()) {
            out.append("| Rule | What production does today | Code |\n|---|---|---|\n");
            for (BaselineRuleDto r : b.getRules()) {
                String lines = r.getStartLine() + (r.getEndLine() > r.getStartLine() ? "-" + r.getEndLine() : "");
                String file = r.getFile().substring(r.getFile().lastIndexOf('/') + 1);
                out.append("| `").append(r.getKey()).append("` | ").append(cell(r.getStatement()))
                        .append(r.getServices().size() > 1 ? " *(binds " + String.join(", ", r.getServices().subList(1, r.getServices().size())) + ")*" : "")
                        .append(" | [").append(file).append(" ").append(lines).append("](").append(b.getRepoUrl()).append("/blob/")
                        .append(b.getCommit()).append("/").append(r.getFile()).append("#L").append(r.getStartLine())
                        .append(r.getEndLine() > r.getStartLine() ? "-L" + r.getEndLine() : "").append(") |\n");
            }
            out.append('\n');
        }
        out.append(config.getReviewers().isEmpty()
                ? "Nobody can decide these yet: list the tech leads in `" + ReviewerConfig.FILE + "` on `" + branch + "` first.\n\n"
                : "Reviewers (" + config.mentions() + "), decide each rule here:\n\n");
        out.append(AcceptCommand.baselineUsage()).append('\n');
        if (!b.getDropped().isEmpty()) {
            out.append("\n<details><summary>Left out: ").append(b.getDropped().size())
                    .append(" rules Claude gave that did not match the code</summary>\n\n");
            b.getDropped().forEach(d -> out.append("- ").append(d).append('\n'));
            out.append("\n</details>\n");
        }
        if (!b.getNotRead().isEmpty()) {
            out.append("\n<details><summary>Not read: ").append(b.getNotRead().size())
                    .append(" files (the input was full), so rules there may be missing</summary>\n\n");
            b.getNotRead().forEach(f -> out.append("- `").append(f).append("`\n"));
            out.append("\n</details>\n");
        }
        return out.toString();
    }

    private void reply(RepoRefDto repo, int number, String text) {
        github.postPullRequestComment(repo, number, text);
    }

    private static AuditEventDto.AuditEventDtoBuilder event(AuditEventType type, RepoRefDto repo, Integer number, String who) {
        return AuditEventDto.builder().type(type).repo(repo.getFullName()).pullRequest(number).actor(who);
    }

    private static String cell(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    private static String lower(String s) {
        return s == null || s.isEmpty() ? "" : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private static String names(List<RepoRefDto> repos) {
        return String.join(", ", repos.stream().map(RepoRefDto::getFullName).toList());
    }
}
