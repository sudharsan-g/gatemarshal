package com.gatemarshal.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.gatemarshal.context.ContextBuilder;
import com.gatemarshal.context.DriftContextDto;
import com.gatemarshal.context.LedgerClient;
import com.gatemarshal.context.LedgerRuleDto;
import com.gatemarshal.drift.DriftCheckRequestDto;
import com.gatemarshal.drift.DriftChecker;
import com.gatemarshal.drift.DriftResult;
import com.gatemarshal.drift.EvidenceGuard;
import com.gatemarshal.github.api.GitHubClient;
import com.gatemarshal.github.dto.PullRequestFileDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.TrackerClient;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Offline eval (T21): runs the real drift check (GitHub context, tracker story, ledger as it was,
 * the configured engine, the guardrail) over every case in eval/cases.json, without posting
 * anything, and scores what it says against what the case expects.
 */
@Slf4j
@Component
public class EvalRunner {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").withZone(ZoneOffset.UTC);

    private final GitHubClient github;
    private final TrackerClient tracker;
    private final LedgerClient ledger;
    private final ContextBuilder contextBuilder;
    private final DriftChecker checker;
    private final Map<String, Long> installations = new HashMap<>();

    public EvalRunner(GitHubClient github, TrackerClient tracker, LedgerClient ledger, ContextBuilder contextBuilder,
            DriftChecker checker) {
        this.github = github;
        this.tracker = tracker;
        this.ledger = ledger;
        this.contextBuilder = contextBuilder;
        this.checker = checker;
    }

    /** eval/cases.json, from the repo root or from backend/. */
    public static Path defaultCasesFile() {
        Path here = Path.of("eval", "cases.json");
        return Files.exists(here) ? here : Path.of("..", "eval", "cases.json");
    }

    /**
     * Runs the cases (all when {@code only} is empty) and writes eval/results/&lt;time&gt;.md and .json.
     *
     * @return the run, with the report paths logged
     */
    public EvalRunDto run(Path casesFile, Set<String> only) {
        return run(casesFile, only, 1);
    }

    /**
     * Runs each case {@code rounds} times in a row, so answers that change from run to run show up
     * as unstable cases (T43).
     */
    public EvalRunDto run(Path casesFile, Set<String> only, int rounds) {
        int times = Math.max(1, rounds);
        JsonNode doc;
        try {
            doc = JSON.readTree(Files.readString(casesFile));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + casesFile, e);
        }
        String owner = doc.path("owner").asString();
        List<String> mergeOrder = new ArrayList<>();
        doc.path("merge_order").forEach(k -> mergeOrder.add(k.asString()));

        EvalRunDto.EvalRunDtoBuilder run = EvalRunDto.builder().startedAt(Instant.now()).engine(checker.getDescription())
                .rounds(times);
        for (JsonNode node : doc.path("cases")) {
            EvalCase c = new EvalCase(node);
            if (!only.isEmpty() && !only.contains(c.getId())) {
                continue;
            }
            for (int round = 1; round <= times; round++) {
                long started = System.currentTimeMillis();
                CaseScoreDto score;
                try {
                    score = runCase(owner, c, mergeOrder, started);
                } catch (RuntimeException e) {
                    log.error("Eval {}: could not run", c.getId(), e);
                    score = EvalScorer.failed(c, e.getClass().getSimpleName() + ": " + e.getMessage(),
                            System.currentTimeMillis() - started);
                }
                score = score.toBuilder().round(round).build();
                log.info("Eval {}{}: {} (verdict {}, caught {}, missed {}, false alarms {})", c.getId(),
                        times == 1 ? "" : " round " + round, score.isPassed() ? "pass" : "FAIL", score.getVerdict(),
                        score.getCaught(), score.getMissed(), score.getFalseAlarms());
                run.score(score);
            }
        }
        EvalRunDto done = run.build();
        write(casesFile, done);
        return done;
    }

    private CaseScoreDto runCase(String owner, EvalCase c, List<String> mergeOrder, long started) {
        long installation = installations.computeIfAbsent(c.getRepo(), r -> github.getRepoInstallationId(owner, r));
        RepoRefDto repo = RepoRefDto.builder().owner(owner).name(c.getRepo()).installationId(installation).build();
        String headSha = github.resolveCommit(repo, c.getHead());
        List<PullRequestFileDto> files = github.compareFiles(repo, c.getBase(), headSha);

        StoryDto story = null;
        if (tracker.isConfigured()) {
            Optional<StoryDto> found = tracker.findStory(c.getStory());
            if (found.isEmpty()) {
                return EvalScorer.failed(c, "story " + c.getStory() + " not found", System.currentTimeMillis() - started);
            }
            story = found.get();
            story = asOf(story, notYetMerged(c, mergeOrder));
            if (c.getStoryUpdate() != null) {
                story = story.toBuilder().description(story.getDescription() + "\n\n" + c.getStoryUpdate()).build();
            }
        }
        String title = c.getStory() + ": " + (story == null ? c.getHead() : story.getSummary());
        List<LedgerRuleDto> rules = ledger.rulesAsOf(c.getRepo(), installation, notYetMerged(c, mergeOrder));
        String storyText = title + (story == null ? "" : "\n" + story.getSummary() + "\n" + story.getDescription()
                + "\n" + (story.getPlan() == null ? "" : story.getPlan()));
        DriftContextDto context = contextBuilder.build("eval " + c.getId(), repo, files, headSha, rules, storyText);

        Optional<DriftResult> result = checker.check(DriftCheckRequestDto.builder()
                .repo(repo)
                .pullRequestNumber(0)
                .title(title)
                .baseRef("main")
                .headRef(c.getHead())
                .headSha(headSha)
                .storyKey(c.getStory())
                .story(story)
                .diff(context.getDiff())
                .changedFiles(context.getChangedFiles())
                .ledgerRules(context.getLedgerRules())
                .build());
        if (result.isEmpty()) {
            return EvalScorer.failed(c, checker.getDescription() + " gave no result", System.currentTimeMillis() - started);
        }
        Map<String, Optional<String>> fetched = new HashMap<>();
        EvidenceGuard.Outcome guarded = EvidenceGuard.apply(result.get(), EvidenceGuard.sources(story, context,
                path -> fetched.computeIfAbsent(path, p -> github.getFileContent(repo, p, headSha))));
        log.info("Eval {}: {}", c.getId(), guarded.getSummary());
        return EvalScorer.score(c, guarded.getResult(), System.currentTimeMillis() - started);
    }

    /**
     * The story as it looked before it merged: siblings merged at or after it are left out of the
     * epic, as the ledger leaves out their rules (T43). Otherwise a sprint 6 story is judged against
     * what its sprint 7 siblings built later.
     */
    static StoryDto asOf(StoryDto story, Set<String> notYetMerged) {
        if (notYetMerged.isEmpty() || story.getSiblings() == null) {
            return story;
        }
        return story.toBuilder().clearSiblings()
                .siblings(story.getSiblings().stream().filter(s -> !notYetMerged.contains(s.getKey())).toList())
                .build();
    }

    /** The stories merged at or after this case's story; "end of sprint 7" means none. */
    static Set<String> notYetMerged(EvalCase c, List<String> mergeOrder) {
        String asOf = c.getLedgerAsOf();
        if (asOf == null || !asOf.startsWith("before ")) {
            return Set.of();
        }
        int at = mergeOrder.indexOf(asOf.substring("before ".length()));
        return at < 0 ? Set.of() : new LinkedHashSet<>(mergeOrder.subList(at, mergeOrder.size()));
    }

    private static void write(Path casesFile, EvalRunDto run) {
        Path dir = casesFile.toAbsolutePath().getParent().resolve("results");
        String name = FILE_TIME.format(run.getStartedAt());
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".md"), EvalReport.markdown(run));
            Files.writeString(dir.resolve(name + ".json"), EvalReport.json(run));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the eval report to " + dir, e);
        }
        log.info("Eval done: {}. Report: {}", run.getSummary(), dir.resolve(name + ".md").normalize());
    }
}
