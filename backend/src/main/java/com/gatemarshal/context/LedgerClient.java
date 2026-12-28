package com.gatemarshal.context;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.api.GitHubApiException;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the current rules from the ledger repository's index (ledger.json on its main branch),
 * through the same App installation as the PR. Each entry of "rules":
 * {"key", "statement", "service", "services", "story_key", "status", "code_ref": {"file", ...}};
 * only status "current" (or no status) counts. "services" lists every service a rule binds, so a
 * contract between two services (checkout reads payment's response) reaches PRs in either. No ledger repo, no file or no access means no rules.
 */
@Slf4j
@Component
public class LedgerClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GitHubClient github;
    private final String ledgerRepo;
    private final String branch;

    public LedgerClient(GitHubClient github, @Value("${gatemarshal.ledger.repo:}") String ledgerRepo,
            @Value("${gatemarshal.ledger.branch:main}") String branch) {
        this.github = github;
        this.ledgerRepo = ledgerRepo == null ? "" : ledgerRepo.strip();
        this.branch = branch;
        if (isConfigured()) {
            log.info("Ledger: {} branch {}", this.ledgerRepo, branch);
        } else {
            log.warn("Ledger: LEDGER_REPO is not set, drift checks run without ledger rules");
        }
    }

    public boolean isConfigured() {
        return ledgerRepo.contains("/");
    }

    /** Current rules of one service; empty when the ledger has none or cannot be read. */
    public List<LedgerRuleDto> currentRules(String service, long installationId) {
        Optional<String> index = readIndex(installationId);
        if (index.isEmpty()) {
            return List.of();
        }
        List<LedgerRuleDto> rules = parse(index.get(), service);
        if (rules.isEmpty()) {
            log.warn("Ledger {} branch {} has no current rules for {}", ledgerRepo, branch, service);
        }
        return rules;
    }

    /**
     * The rules of one service as they were before {@code notYetMerged} merged: each rule at its
     * latest timeline entry from another story, and rules only those stories made left out. Used
     * by the eval harness (T21) so a story never sees the rule it creates.
     */
    public List<LedgerRuleDto> rulesAsOf(String service, long installationId, java.util.Set<String> notYetMerged) {
        return readIndex(installationId).map(index -> parseAsOf(index, service, notYetMerged)).orElse(List.of());
    }

    static List<LedgerRuleDto> parseAsOf(String ledgerJson, String service, java.util.Set<String> notYetMerged) {
        java.util.Map<String, JsonNode> byKey = new java.util.HashMap<>();
        for (JsonNode rule : JSON.readTree(ledgerJson).path("rules")) {
            byKey.put(text(rule, "key"), rule);
        }
        List<LedgerRuleDto> rules = new ArrayList<>();
        for (LedgerRuleDto current : parse(ledgerJson, service)) {
            JsonNode then = null;
            for (JsonNode entry : byKey.get(current.getKey()).path("timeline")) {
                if (!notYetMerged.contains(text(entry, "story_key"))) {
                    then = entry;
                }
            }
            if (then != null) {
                rules.add(current.toBuilder().statement(text(then, "statement")).storyKey(text(then, "story_key")).build());
            }
        }
        return rules;
    }

    /** The whole ledger.json, or empty when there is no ledger or it cannot be read. */
    public Optional<String> index(long installationId) {
        return readIndex(installationId);
    }

    private Optional<String> readIndex(long installationId) {
        if (!isConfigured()) {
            return Optional.empty();
        }
        RepoRefDto repo = RepoRefDto.builder()
                .owner(ledgerRepo.substring(0, ledgerRepo.indexOf('/')))
                .name(ledgerRepo.substring(ledgerRepo.indexOf('/') + 1))
                .installationId(installationId)
                .build();
        Optional<String> index;
        try {
            index = github.getFileContent(repo, "ledger.json", branch);
        } catch (GitHubApiException e) {
            log.warn("Cannot read ledger.json from {} (HTTP {}): checking without ledger rules", ledgerRepo, e.getStatus());
            return Optional.empty();
        }
        if (index.isEmpty()) {
            log.warn("{} has no ledger.json: checking without ledger rules", ledgerRepo);
        }
        return index;
    }

    public static List<LedgerRuleDto> parse(String ledgerJson, String service) {
        List<LedgerRuleDto> rules = new ArrayList<>();
        for (JsonNode rule : JSON.readTree(ledgerJson).path("rules")) {
            String status = text(rule, "status");
            if (!appliesTo(rule, service) || (status != null && !"current".equals(status))) {
                continue;
            }
            LedgerRuleDto.LedgerRuleDtoBuilder built = LedgerRuleDto.builder();
            java.util.Set<String> services = new java.util.LinkedHashSet<>();
            if (text(rule, "service") != null) {
                services.add(text(rule, "service"));
            }
            rule.path("services").forEach(other -> services.add(other.asString()));
            built.services(services);
            rules.add(built
                    .key(text(rule, "key"))
                    .statement(text(rule, "statement"))
                    .service(text(rule, "service"))
                    .storyKey(text(rule, "story_key"))
                    .codeFile(text(rule.path("code_ref"), "file"))
                    .build());
        }
        return rules;
    }

    private static boolean appliesTo(JsonNode rule, String service) {
        if (service.equals(text(rule, "service"))) {
            return true;
        }
        for (JsonNode other : rule.path("services")) {
            if (service.equals(other.asString())) {
                return true;
            }
        }
        return false;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }
}
