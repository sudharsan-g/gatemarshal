package com.gatemarshal.dashboard;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.gatemarshal.audit.AuditEventDto;
import com.gatemarshal.audit.AuditEventType;
import com.gatemarshal.audit.AuditLog;
import com.gatemarshal.audit.CheckRunRecordDto;
import com.gatemarshal.dashboard.AskDtos.AskAnswerDto;
import com.gatemarshal.dashboard.AskDtos.AskRequestDto;
import com.gatemarshal.dashboard.DashboardDtos.DriftDto;
import com.gatemarshal.dashboard.DashboardDtos.GraphDto;
import com.gatemarshal.dashboard.DashboardDtos.OverviewDto;
import com.gatemarshal.dashboard.DashboardDtos.ReleaseNotesDto;
import com.gatemarshal.dashboard.DashboardDtos.RuleDetailDto;
import com.gatemarshal.dashboard.DashboardDtos.RuleSummaryDto;
import com.gatemarshal.dashboard.DashboardDtos.StoryDetailDto;
import com.gatemarshal.dashboard.DashboardDtos.StorySummaryDto;
import com.gatemarshal.dashboard.DashboardDtos.TrendDto;

/** The dashboard's read-only API over the ledger (T31). */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService ledger;
    private final AskService ask;
    private final AuditLog audit;

    public DashboardController(DashboardService ledger, AskService ask, AuditLog audit) {
        this.ledger = ledger;
        this.ask = ask;
        this.audit = audit;
    }

    /**
     * The audit log (T41), newest first: every check, approval, refused approval, rule decision and
     * ledger record. Filter by repo (owner/name), PR number and event type.
     */
    @GetMapping("/audit")
    public List<AuditEventDto> audit(@RequestParam(required = false) String repo,
            @RequestParam(name = "pr", required = false) Integer pullRequest,
            @RequestParam(required = false) String type, @RequestParam(defaultValue = "200") int limit) {
        AuditEventType wanted;
        try {
            wanted = type == null || type.isBlank() ? null : AuditEventType.fromApiValue(type);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown audit event type " + type);
        }
        return audit.recent(repo == null || repo.isBlank() ? null : repo, pullRequest, wanted, limit);
    }

    /** The saved check runs of a repo and PR, newest first, without their prompts (T41). */
    @GetMapping("/audit/runs")
    public List<CheckRunRecordDto> runs(@RequestParam(required = false) String repo,
            @RequestParam(name = "pr", required = false) Integer pullRequest, @RequestParam(defaultValue = "100") int limit) {
        return audit.runs(repo == null || repo.isBlank() ? null : repo, pullRequest, limit);
    }

    /** One check run: the prompt sent to Claude, its answer and the result posted (T41). */
    @GetMapping("/audit/runs/{id}")
    public CheckRunRecordDto run(@PathVariable String id) {
        return audit.findRun(id).orElseThrow(() -> notFound("check run " + id));
    }

    /** Ask the graph (T36): an answer from the ledger, with citations. */
    @PostMapping("/ask")
    public AskAnswerDto ask(@RequestBody AskRequestDto request) {
        try {
            return ask.ask(request.getQuestion());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/overview")
    public OverviewDto overview() {
        return ledger.view().overview(ledger.getLedgerRepo(), ledger.getBranch());
    }

    @GetMapping("/graph")
    public GraphDto graph() {
        return ledger.view().graph();
    }

    @GetMapping("/stories")
    public List<StorySummaryDto> stories() {
        return ledger.view().stories();
    }

    @GetMapping("/stories/{key}")
    public StoryDetailDto story(@PathVariable String key) {
        return ledger.view().story(key).orElseThrow(() -> notFound("story " + key));
    }

    @GetMapping("/rules")
    public List<RuleSummaryDto> rules() {
        return ledger.view().rules();
    }

    @GetMapping("/rules/{key}")
    public RuleDetailDto rule(@PathVariable String key) {
        return ledger.view().rule(key).orElseThrow(() -> notFound("rule " + key));
    }

    @GetMapping("/drifts")
    public List<DriftDto> drifts() {
        return ledger.view().drifts();
    }

    @GetMapping("/trends")
    public List<TrendDto> trends() {
        return ledger.view().trends();
    }

    @GetMapping("/release-notes/{sprint}")
    public ReleaseNotesDto releaseNotes(@PathVariable int sprint) {
        return ledger.view().releaseNotes(sprint);
    }

    private static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "The ledger has no " + what + ".");
    }
}
