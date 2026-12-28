package com.gatemarshal.dashboard;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.gatemarshal.github.api.GitHubAppJwtFactory;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;

/**
 * Reads the ledger repo for the dashboard (T31), as GateMarshal's GitHub App. The ledger is read at
 * one commit and kept for a short while, so a page's calls see the same ledger and GitHub isn't
 * asked on every click; nodes are read at that commit when a page needs them.
 */
@Slf4j
@Service
public class DashboardService {

    private static final Duration KEEP = Duration.ofSeconds(20);

    private final GitHubClient github;
    private final GitHubAppJwtFactory appCredentials;
    private final String ledgerRepo;
    private final String branch;
    private final Clock clock;
    private volatile Snapshot snapshot;
    private volatile RepoRefDto ref;

    public DashboardService(GitHubClient github, GitHubAppJwtFactory appCredentials, @Value("${gatemarshal.ledger.repo:}") String ledgerRepo,
            @Value("${gatemarshal.ledger.branch:main}") String branch, Clock clock) {
        this.github = github;
        this.appCredentials = appCredentials;
        this.ledgerRepo = ledgerRepo == null ? "" : ledgerRepo.strip();
        this.branch = branch;
        this.clock = clock;
    }

    public String getLedgerRepo() {
        return ledgerRepo;
    }

    public String getBranch() {
        return branch;
    }

    public LedgerView view() {
        Snapshot current = snapshot;
        if (current != null && current.until.isAfter(clock.instant())) {
            return current.view;
        }
        if (!ledgerRepo.contains("/") || !appCredentials.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "GateMarshal has no ledger to show: set LEDGER_REPO and the GitHub App settings.");
        }
        RepoRefDto repo = repo();
        String commit = github.resolveCommit(repo, branch);
        String index = github.getFileContent(repo, "ledger.json", commit).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, ledgerRepo + " has no ledger.json on " + branch + "."));
        Map<String, Optional<String>> nodes = new ConcurrentHashMap<>();
        LedgerView view = new LedgerView(index, path -> nodes.computeIfAbsent(path, p -> github.getFileContent(repo, p, commit)));
        snapshot = new Snapshot(view, clock.instant().plus(KEEP));
        log.debug("Dashboard: read {} at {} ({})", ledgerRepo, commit.substring(0, 7), branch);
        return view;
    }

    private RepoRefDto repo() {
        if (ref == null) {
            String owner = ledgerRepo.substring(0, ledgerRepo.indexOf('/'));
            String name = ledgerRepo.substring(ledgerRepo.indexOf('/') + 1);
            ref = RepoRefDto.builder().owner(owner).name(name).installationId(github.getRepoInstallationId(owner, name)).build();
        }
        return ref;
    }

    private static final class Snapshot {
        private final LedgerView view;
        private final Instant until;

        private Snapshot(LedgerView view, Instant until) {
            this.view = view;
            this.until = until;
        }
    }
}
