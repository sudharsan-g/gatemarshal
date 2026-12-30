package com.gatemarshal.approval;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.gatemarshal.audit.AuditEventDto;
import com.gatemarshal.audit.AuditEventType;
import com.gatemarshal.audit.AuditLog;
import com.gatemarshal.drift.DriftCheckState;
import com.gatemarshal.drift.DriftReport;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.drift.DriftStateCodec;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.ActorDto;
import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.IssueCommentDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.ledger.LedgerWriter;
import com.gatemarshal.ledger.RuleReview;
import com.gatemarshal.tracker.TrackerClient;

import lombok.extern.slf4j.Slf4j;

/**
 * Authorized-only approval (T23). A reviewer accepts a drift with
 * {@code /gatemarshal accept <drift number> <reason>}; GateMarshal records it in its PR comment and
 * the check passes once every drift is accepted. The "Accept drift" button only shows how, because
 * a button cannot carry a reason. Every refusal is answered on the PR, so nobody is left guessing.
 */
@Slf4j
@Component
public class ApprovalService {

    public static final String ACCEPT_ACTION = "accept";

    private final GitHubClient github;
    private final ReviewerConfigLoader reviewers;
    private final DriftStateCodec codec;
    private final TrackerClient tracker;
    private final LedgerWriter ledger;
    private final Clock clock;
    private final AuditLog audit;

    public ApprovalService(GitHubClient github, ReviewerConfigLoader reviewers, DriftStateCodec codec,
            TrackerClient tracker, LedgerWriter ledger, Clock clock, AuditLog audit) {
        this.github = github;
        this.reviewers = reviewers;
        this.codec = codec;
        this.tracker = tracker;
        this.ledger = ledger;
        this.clock = clock;
        this.audit = audit;
    }

    /** An audit event for this PR, to fill in and record (T41). */
    private static AuditEventDto.AuditEventDtoBuilder event(AuditEventType type, RepoRefDto repo, PullRequestDto pr, String who) {
        return AuditEventDto.builder().type(type).repo(repo.getFullName()).pullRequest(pr.getNumber())
                .headSha(pr.getHeadSha()).actor(who);
    }

    public void onCommand(PullRequestCommentEventDto e) {
        List<String> commands = AcceptCommand.split(e.getBody());
        if (commands.size() <= 1) {
            onOneCommand(e);
            return;
        }
        // Several /gatemarshal lines in one comment: each runs on its own, in order, with its own reply.
        for (String command : commands) {
            onOneCommand(e.toBuilder().body(command).build());
        }
    }

    private void onOneCommand(PullRequestCommentEventDto e) {
        RepoRefDto repo = e.getRepo();
        int number = e.getPullRequestNumber();
        String who = e.getCommenter().getLogin();
        AcceptCommand command = AcceptCommand.parse(e.getBody());
        String where = repo.getFullName() + "#" + number;

        if (command.getKind() == AcceptCommand.Kind.HELP) {
            reply(repo, number, "@" + who + ", GateMarshal commands:\n\n" + AcceptCommand.usage());
            return;
        }
        if (command.getKind() == AcceptCommand.Kind.BASELINE) {
            reply(repo, number, "@" + who + ", `/gatemarshal baseline` reads a whole service's rules from its code. Type it "
                    + "on an issue in the service's repo, not on a PR: the PR's own rules are read when it is checked.");
            return;
        }
        if (command.getKind() == AcceptCommand.Kind.UNKNOWN) {
            String typed = command.getWord() == null ? "" : " " + command.getWord();
            String extra = "reject".equalsIgnoreCase(command.getWord())
                    ? " There is no reject: a drift blocks the merge until the code is fixed or a reviewer accepts it."
                    : "";
            reply(repo, number, "@" + who + ", GateMarshal doesn't know `/gatemarshal" + typed + "`." + extra
                    + " The commands are:\n\n" + AcceptCommand.usage());
            log.info("{}: unknown command '{}' from {}", where, command.getWord(), who);
            return;
        }

        PullRequestDto pr = github.getPullRequest(repo, number);
        Optional<String> refused = ApprovalPolicy.refusal(e.getCommenter(), pr.getAuthorLogin(),
                reviewers.load(repo, pr.getBaseRef()));
        if (refused.isPresent()) {
            reply(repo, number, refused.get());
            log.info("{}: accept by {} refused", where, who);
            audit.record(event(AuditEventType.APPROVAL_REFUSED, repo, pr, who).outcome("refused")
                    .summary("/gatemarshal " + command.getKind().name().toLowerCase(java.util.Locale.ROOT) + " refused")
                    .reason(refused.get()).build());
            return;
        }
        if (command.getKind() == AcceptCommand.Kind.CONFIRM || command.getKind() == AcceptCommand.Kind.DROP) {
            reviewRules(e, command, pr, where);
            return;
        }
        Optional<DriftCheckState> loaded = loadState(repo, pr, who);
        if (loaded.isEmpty()) {
            return;
        }
        DriftCheckState state = loaded.get();
        List<Integer> open = state.openDrifts();

        Integer drift = command.getDriftNumber();
        if (drift == null) {
            if (open.size() != 1) {
                reply(repo, number, "@" + who + ", say which drift to accept: `/gatemarshal accept <drift number> <reason>`."
                        + "\n\n" + openList(state));
                return;
            }
            drift = open.get(0);
        }
        int count = state.getDrifts().size();
        if (drift < 1 || drift > count) {
            reply(repo, number, "@" + who + ", there is no drift " + drift + " on this PR. "
                    + (count == 1 ? "It has 1 drift." : "Its drifts are 1 to " + count + ".") + "\n\n" + openList(state));
            return;
        }
        Optional<DriftCheckState.Acceptance> already = state.acceptanceOf(drift);
        if (already.isPresent()) {
            reply(repo, number, "@" + who + ", drift " + drift + " is already accepted by @" + already.get().getBy() + ".");
            return;
        }
        if (!command.hasReason()) {
            reply(repo, number, "@" + who + ", a reason is required to accept a drift: `/gatemarshal accept " + drift
                    + " <reason>`.");
            return;
        }

        DriftResult.Drift accepting = state.getDrifts().get(drift - 1);
        String title = accepting.getTitle();
        DriftCheckState accepted = state.toBuilder().acceptance(DriftCheckState.Acceptance.builder()
                .drift(drift).title(title).by(who).reason(command.getReason()).at(clock.instant().toString())
                .commit(state.getHeadSha()).build()).build();
        github.upsertPullRequestComment(repo, number, codec.commentBody(accepted, repo, number));
        github.updateCheckRun(repo, accepted.getCheckRunId(), DriftReport.checkRun(accepted, repo, number));

        List<Integer> stillOpen = accepted.openDrifts();
        String status = stillOpen.isEmpty() && accepted.pendingRules().isEmpty()
                ? "Every drift is accepted, so the GateMarshal check passes."
                : stillOpen.isEmpty() ? "Every drift is accepted. " + stillBlocking(accepted)
                : (stillOpen.size() == 1 ? "1 drift is still open." : stillOpen.size() + " drifts are still open.")
                        + " The check stays red until each is fixed or accepted.";
        String noted = writeBack(state.getStoryKey(), accepting, repo, pr, who, command.getReason(), where);
        reply(repo, number, "Drift " + drift + " (" + title + ") accepted by @" + who + ": " + command.getReason()
                + "\n\n" + status + noted);
        log.info("{}: drift {} '{}' accepted by {} ({} open)", where, drift, title, who, stillOpen.size());
        audit.record(event(AuditEventType.ACCEPT, repo, pr, who).storyKey(state.getStoryKey())
                .outcome(stillOpen.isEmpty() ? "all accepted" : stillOpen.size() + " open")
                .summary("Drift " + drift + " accepted: " + title).reason(command.getReason()).build());
    }

    /**
     * T30: confirm or drop new rules. Before the merge they are kept with the check, which stays red
     * until every new rule is decided; after it (a rule left waiting) they change the ledger.
     */
    private void reviewRules(PullRequestCommentEventDto e, AcceptCommand command, PullRequestDto pr, String where) {
        String who = e.getCommenter().getLogin();
        if (!pr.isMerged()) {
            decideOnOpenPr(e.getRepo(), pr, command, who, where);
            return;
        }
        String url = "https://github.com/" + e.getRepo().getFullName() + "/pull/" + pr.getNumber();
        String answer = ledger.reviewRules(e.getRepo(), pr.getNumber(), RuleReview.Request.builder()
                .pullRequestUrl(url).drop(command.getKind() == AcceptCommand.Kind.DROP).ruleKeys(command.getRuleKeys())
                .allRules(command.isAllRules()).statement(command.getStatement()).reason(command.getReason()).by(who)
                .on(java.time.LocalDate.ofInstant(clock.instant(), clock.getZone())).build());
        reply(e.getRepo(), pr.getNumber(), answer);
        log.info("{}: {} {} by {}", where, command.getKind(), command.isAllRules() ? "all" : command.getRuleKeys(), who);
        boolean drop = command.getKind() == AcceptCommand.Kind.DROP;
        audit.record(event(drop ? AuditEventType.RULE_DROPPED : AuditEventType.RULE_CONFIRMED, e.getRepo(), pr, who)
                .outcome("after merge").summary((command.isAllRules() ? "All rules" : String.join(", ", command.getRuleKeys()))
                        + (drop ? " dropped" : " confirmed") + " in the ledger")
                .reason(drop ? command.getReason() : command.getStatement()).build());
    }

    private void decideOnOpenPr(RepoRefDto repo, PullRequestDto pr, AcceptCommand command, String who, String where) {
        int number = pr.getNumber();
        boolean drop = command.getKind() == AcceptCommand.Kind.DROP;
        String verb = drop ? "drop" : "confirm";
        Optional<DriftCheckState> loaded = github.getGateMarshalComment(repo, number).flatMap(c -> codec.read(c.getBody()));
        if (loaded.isEmpty()) {
            reply(repo, number, "@" + who + ", GateMarshal has no result on this PR yet. Use **Re-run** on the GateMarshal check.");
            return;
        }
        DriftCheckState state = loaded.get();
        if (state.getHeadSha() == null || !state.getHeadSha().equals(pr.getHeadSha())) {
            reply(repo, number, "@" + who + ", the GateMarshal result is for an older commit. Wait for the check on `"
                    + shortSha(pr.getHeadSha()) + "`, then " + verb + ".");
            return;
        }
        if (state.getNewRules().isEmpty()) {
            reply(repo, number, "@" + who + ", this PR adds no new rules to the ledger, so there is nothing to " + verb + ".");
            return;
        }
        String list = "New rules on this PR: " + String.join(", ", state.getNewRules().stream().map(k -> "`" + k + "`").toList()) + ".";
        List<String> targets = command.isAllRules() ? state.pendingRules() : command.getRuleKeys();
        if (targets.isEmpty()) {
            reply(repo, number, command.isAllRules()
                    ? "@" + who + ", every new rule on this PR is already confirmed or dropped."
                    : "@" + who + ", say which rule: `/gatemarshal " + verb + " <rule key>`. " + list);
            return;
        }
        for (String key : targets) {
            if (!state.getNewRules().contains(key)) {
                reply(repo, number, "@" + who + ", there is no new rule `" + key + "` on this PR. " + list);
                return;
            }
        }
        if (command.getStatement() != null && (targets.size() != 1 || command.getStatement().isBlank())) {
            reply(repo, number, "@" + who + ", reword one rule at a time: `/gatemarshal confirm <rule key> as <rule in your words>`.");
            return;
        }
        if (drop && !command.hasReason()) {
            reply(repo, number, "@" + who + ", a reason is required to drop a rule: `/gatemarshal drop " + targets.get(0) + " <reason>`.");
            return;
        }

        DriftCheckState.DriftCheckStateBuilder next = state.toBuilder().clearRuleDecisions();
        state.getRuleDecisions().stream().filter(d -> !targets.contains(d.getKey())).forEach(next::ruleDecision);
        for (String key : targets) {
            next.ruleDecision(DriftCheckState.RuleDecision.builder().key(key).dropped(drop)
                    .statement(drop ? null : command.getStatement()).reason(drop ? command.getReason() : null)
                    .by(who).at(clock.instant().toString()).build());
        }
        DriftCheckState decided = next.build();
        github.upsertPullRequestComment(repo, number, codec.commentBody(decided, repo, number));
        github.updateCheckRun(repo, decided.getCheckRunId(), DriftReport.checkRun(decided, repo, number));

        String what = targets.size() == 1 ? "Rule `" + targets.get(0) + "`" : targets.size() + " new rules";
        String done = drop ? " dropped by @" + who + ": " + sentence(command.getReason()) + " It won't be recorded in the ledger."
                : " confirmed by @" + who + (command.getStatement() == null ? "." : " as: " + sentence(command.getStatement()))
                        + " " + (targets.size() == 1 ? "It goes" : "They go") + " into the ledger as current when this PR merges.";
        reply(repo, number, what + done + "\n\n" + stillBlocking(decided));
        log.info("{}: {} {} by {} before the merge ({} rules waiting)", where, verb, targets, who, decided.pendingRules().size());
        audit.record(event(drop ? AuditEventType.RULE_DROPPED : AuditEventType.RULE_CONFIRMED, repo, pr, who)
                .storyKey(state.getStoryKey()).outcome(decided.pendingRules().size() + " waiting")
                .summary(String.join(", ", targets) + (drop ? " dropped" : " confirmed") + " before the merge")
                .reason(drop ? command.getReason() : command.getStatement()).build());
    }

    private static String sentence(String text) {
        return text.endsWith(".") || text.endsWith("!") || text.endsWith("?") ? text : text + ".";
    }

    /** What still keeps the check red, or that it passes. */
    private static String stillBlocking(DriftCheckState state) {
        List<String> left = new java.util.ArrayList<>();
        int rules = state.pendingRules().size();
        if (rules > 0) {
            left.add(rules == 1 ? "1 new rule is still waiting" : rules + " new rules are still waiting");
        }
        int drifts = state.isAcceptable() ? state.openDrifts().size() : 0;
        if (drifts > 0) {
            left.add(drifts == 1 ? "1 drift is still open" : drifts + " drifts are still open");
        }
        if (!left.isEmpty()) {
            return String.join(" and ", left) + ", so the check stays red.";
        }
        return DriftReport.conclusion(state.getResult(), DriftReport.context(state, null, 0)) == com.gatemarshal.github.dto.CheckRunConclusion.SUCCESS
                ? "Nothing is left open, so the GateMarshal check passes."
                : "Every new rule is decided.";
    }

    /**
     * T25: notes the accept on the story, so the story owner sees what was agreed in code. The accept
     * stands even if the tracker can't be reached; the reply then says so.
     */
    private String writeBack(String storyKey, DriftResult.Drift drift, RepoRefDto repo, PullRequestDto pr, String who,
            String reason, String where) {
        if (storyKey == null || !tracker.isConfigured()) {
            return "";
        }
        StringBuilder text = new StringBuilder("Accepted drift: ").append(drift.getTitle())
                .append("\n\nApproved in ").append(repo.getName()).append(" PR #").append(pr.getNumber())
                .append(" by @").append(who).append(" on ").append(clock.instant().toString(), 0, 10).append('.')
                .append("\n\nReason: ").append(reason);
        if (drift.getStoryQuote() != null && !drift.getStoryQuote().isBlank()) {
            text.append("\n\nThe story says: \"").append(drift.getStoryQuote().strip()).append('"');
        }
        if (pr.getHtmlUrl() != null) {
            text.append("\n\n").append(pr.getHtmlUrl());
        }
        try {
            tracker.addComment(storyKey, text.toString());
            log.info("{}: accept noted on {}", where, storyKey);
            return "\n\nNoted on " + storyKey + ".";
        } catch (RuntimeException e) {
            log.warn("{}: could not note the accept on {}: {}", where, storyKey, e.getMessage());
            return "\n\nGateMarshal couldn't note this on " + storyKey + " (" + tracker.getDescription()
                    + " didn't answer); the accept still stands.";
        }
    }

    /** The "Accept drift" button: check the person, then show the command to post. */
    public void onAcceptButton(CheckRunActionEventDto e) {
        if (e.getPullRequestNumbers().isEmpty()) {
            log.info("Accept clicked by {} on {} at {}, but the check is not linked to a PR",
                    e.getSender().getLogin(), e.getRepo().getFullName(), e.getHeadSha());
            return;
        }
        RepoRefDto repo = e.getRepo();
        int number = e.getPullRequestNumbers().get(0);
        ActorDto sender = e.getSender();
        PullRequestDto pr = github.getPullRequest(repo, number);
        Optional<String> refused = ApprovalPolicy.refusal(sender, pr.getAuthorLogin(), reviewers.load(repo, pr.getBaseRef()));
        if (refused.isPresent()) {
            reply(repo, number, refused.get());
            log.info("{}#{}: Accept button by {} refused", repo.getFullName(), number, sender.getLogin());
            audit.record(event(AuditEventType.APPROVAL_REFUSED, repo, pr, sender.getLogin()).outcome("refused")
                    .summary("Accept button refused").reason(refused.get()).build());
            return;
        }
        Optional<DriftCheckState> loaded = loadState(repo, pr, sender.getLogin());
        if (loaded.isEmpty()) {
            return;
        }
        reply(repo, number, "@" + sender.getLogin() + ", to accept a drift, reply here with "
                + "`/gatemarshal accept <drift number> <reason>`. A reason is required.\n\n" + openList(loaded.get()));
        log.info("{}#{}: Accept button by {}, told how to accept", repo.getFullName(), number, sender.getLogin());
    }

    /** The stored check for the PR's head commit, if there is one that can be accepted; otherwise says why not. */
    private Optional<DriftCheckState> loadState(RepoRefDto repo, PullRequestDto pr, String who) {
        int number = pr.getNumber();
        Optional<IssueCommentDto> comment = github.getGateMarshalComment(repo, number);
        Optional<DriftCheckState> state = comment.flatMap(c -> codec.read(c.getBody()));
        if (state.isEmpty()) {
            reply(repo, number, "@" + who + ", GateMarshal has no result it can accept on this PR yet. "
                    + "Use **Re-run** on the GateMarshal check, then accept.");
            return Optional.empty();
        }
        DriftCheckState s = state.get();
        if (s.getHeadSha() == null || !s.getHeadSha().equals(pr.getHeadSha())) {
            reply(repo, number, "@" + who + ", the GateMarshal result is for an older commit. Wait for the check on `"
                    + shortSha(pr.getHeadSha()) + "`, then accept.");
            return Optional.empty();
        }
        if (!s.isAcceptable()) {
            String verdict = s.getResult().getVerdict();
            reply(repo, number, DriftResult.NEEDS_CLARIFICATION.equals(verdict)
                    ? "@" + who + ", this PR needs answers from the story owner, which accepting can't replace. "
                            + "Update the story, then use **Re-run** on the GateMarshal check."
                    : "@" + who + ", there is no drift to accept on this PR.");
            return Optional.empty();
        }
        if (s.openDrifts().isEmpty()) {
            reply(repo, number, "@" + who + ", every drift on this PR is already accepted.");
            return Optional.empty();
        }
        return Optional.of(s);
    }

    private static String openList(DriftCheckState state) {
        return "Open drifts:\n" + state.openDrifts().stream()
                .map(n -> n + ". " + state.getDrifts().get(n - 1).getTitle())
                .collect(Collectors.joining("\n"));
    }

    private void reply(RepoRefDto repo, int number, String body) {
        github.postPullRequestComment(repo, number, body);
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(7, sha.length()));
    }
}
