package com.gatemarshal.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Every check, approval, refused approval, rule decision and ledger record, one JSON object per
 * line (T41). Lines are only ever appended, so the file is the record of who did what and why.
 * Writing never fails a check or a command: a problem with the file is logged and the work goes on.
 */
@Slf4j
@Component
public class AuditLog {

    /** The API returns at most this many events. */
    public static final int MAX_EVENTS = 500;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Null keeps the events in memory only (tests). */
    private final Path file;
    private final Clock clock;
    private final List<AuditEventDto> memory = new ArrayList<>();
    private final java.util.Map<String, CheckRunRecordDto> memoryRuns = new java.util.LinkedHashMap<>();
    private static final java.util.regex.Pattern RUN_ID = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{1,200}");
    private static final java.time.format.DateTimeFormatter RUN_TIME =
            java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(java.time.ZoneOffset.UTC);

    @Autowired
    public AuditLog(@Value("${gatemarshal.audit.file:audit/audit.jsonl}") String file, Clock clock) {
        this(file == null || file.isBlank() ? null : Path.of(file), clock);
    }

    AuditLog(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
        if (file != null) {
            log.info("Audit log: {}", file.toAbsolutePath().normalize());
        }
    }

    /** A log that keeps its events in memory, for tests. */
    public static AuditLog inMemory(Clock clock) {
        return new AuditLog((Path) null, clock);
    }

    public synchronized void record(AuditEventDto event) {
        AuditEventDto stamped = event.getAt() != null ? event : event.toBuilder().at(clock.instant().toString()).build();
        if (file == null) {
            memory.add(stamped);
            return;
        }
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, toJson(stamped) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not write to the audit log {}: {}", file, e.getMessage());
        }
    }

    /**
     * Keeps one check run's prompt and answer in its own file next to the log, runs/ID.json, and
     * returns its id for the audit event; null when it could not be saved.
     */
    public synchronized String saveRun(CheckRunRecordDto run) {
        java.time.Instant now = clock.instant();
        String sha = run.getHeadSha() == null ? "nosha" : run.getHeadSha().substring(0, Math.min(7, run.getHeadSha().length()));
        String repoName = run.getRepo() == null ? "repo" : run.getRepo().substring(run.getRepo().indexOf('/') + 1);
        String id = (RUN_TIME.format(now) + "-" + repoName + "-" + run.getPullRequest() + "-" + sha).replaceAll("[^A-Za-z0-9._-]", "_");
        CheckRunRecordDto saved = run.toBuilder().id(id).at(run.getAt() != null ? run.getAt() : now.toString()).build();
        if (file == null) {
            memoryRuns.put(id, saved);
            return id;
        }
        try {
            Path dir = runsDir();
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(id + ".json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(runJson(saved)),
                    StandardCharsets.UTF_8);
            return id;
        } catch (IOException | RuntimeException e) {
            log.warn("Could not save check run {} to the audit log: {}", id, e.getMessage());
            return null;
        }
    }

    /** One saved run, prompt and answer included. */
    public synchronized java.util.Optional<CheckRunRecordDto> findRun(String id) {
        if (id == null || !RUN_ID.matcher(id).matches()) {
            return java.util.Optional.empty();
        }
        if (file == null) {
            return java.util.Optional.ofNullable(memoryRuns.get(id));
        }
        Path path = runsDir().resolve(id + ".json");
        if (!Files.isRegularFile(path)) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(runFromJson(JSON.readTree(Files.readString(path, StandardCharsets.UTF_8))));
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read check run {}: {}", id, e.getMessage());
            return java.util.Optional.empty();
        }
    }

    /**
     * The runs of a repo and PR, newest first, without their prompts (open one with
     * {@link #findRun}); a null filter matches everything.
     */
    public synchronized List<CheckRunRecordDto> runs(String repo, Integer pullRequest, int limit) {
        List<CheckRunRecordDto> all = new ArrayList<>();
        if (file == null) {
            all.addAll(memoryRuns.values());
        } else if (Files.isDirectory(runsDir())) {
            try (java.util.stream.Stream<Path> files = Files.list(runsDir())) {
                for (Path p : files.filter(f -> f.getFileName().toString().endsWith(".json")).toList()) {
                    try {
                        all.add(runFromJson(JSON.readTree(Files.readString(p, StandardCharsets.UTF_8))));
                    } catch (IOException | RuntimeException e) {
                        log.warn("Skipping unreadable check run {}: {}", p.getFileName(), e.getMessage());
                    }
                }
            } catch (IOException e) {
                log.warn("Could not list check runs: {}", e.getMessage());
            }
        }
        all.sort(java.util.Comparator.comparing(CheckRunRecordDto::getId).reversed());
        int max = Math.max(1, Math.min(limit, MAX_EVENTS));
        return all.stream()
                .filter(r -> (repo == null || repo.equals(r.getRepo())) && (pullRequest == null || pullRequest.equals(r.getPullRequest())))
                .limit(max)
                .map(r -> r.toBuilder().system(null).user(null).answer(null).build())
                .toList();
    }

    private Path runsDir() {
        Path parent = file.toAbsolutePath().getParent();
        return parent.resolve("runs");
    }

    static ObjectNode runJson(CheckRunRecordDto r) {
        ObjectNode node = JSON.createObjectNode();
        node.put("id", r.getId());
        node.put("at", r.getAt());
        node.put("repo", r.getRepo());
        if (r.getPullRequest() != null) {
            node.put("pull_request", r.getPullRequest());
        }
        node.put("story_key", r.getStoryKey());
        node.put("head_sha", r.getHeadSha());
        node.put("engine", r.getEngine());
        node.put("error", r.getError());
        node.put("system", r.getSystem());
        node.put("user", r.getUser());
        node.set("answer", r.getAnswer());
        node.set("posted", r.getPosted());
        return node;
    }

    static CheckRunRecordDto runFromJson(JsonNode n) {
        return CheckRunRecordDto.builder()
                .id(n.path("id").asString(null))
                .at(n.path("at").asString(null))
                .repo(n.path("repo").asString(null))
                .pullRequest(n.path("pull_request").isNumber() ? n.path("pull_request").asInt() : null)
                .storyKey(n.path("story_key").asString(null))
                .headSha(n.path("head_sha").asString(null))
                .engine(n.path("engine").asString(null))
                .error(n.path("error").asString(null))
                .system(n.path("system").asString(null))
                .user(n.path("user").asString(null))
                .answer(n.path("answer").isObject() ? n.path("answer") : null)
                .posted(n.path("posted").isObject() ? n.path("posted") : null)
                .build();
    }

    /**
     * The newest events first, at most {@code limit} (capped at {@link #MAX_EVENTS}), keeping only
     * those that match each filter given; a null filter matches everything.
     */
    public synchronized List<AuditEventDto> recent(String repo, Integer pullRequest, AuditEventType type, int limit) {
        List<AuditEventDto> all = file == null ? new ArrayList<>(memory) : read();
        Collections.reverse(all);
        int max = Math.max(1, Math.min(limit, MAX_EVENTS));
        List<AuditEventDto> out = new ArrayList<>();
        for (AuditEventDto e : all) {
            if ((repo == null || repo.equals(e.getRepo())) && (pullRequest == null || pullRequest.equals(e.getPullRequest()))
                    && (type == null || type == e.getType())) {
                out.add(e);
                if (out.size() == max) {
                    break;
                }
            }
        }
        return out;
    }

    private List<AuditEventDto> read() {
        List<AuditEventDto> events = new ArrayList<>();
        if (!Files.exists(file)) {
            return events;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    try {
                        events.add(fromJson(JSON.readTree(line)));
                    } catch (RuntimeException e) {
                        log.warn("Skipping an unreadable audit log line: {}", e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Could not read the audit log {}: {}", file, e.getMessage());
        }
        return events;
    }

    static String toJson(AuditEventDto e) {
        ObjectNode node = JSON.createObjectNode();
        node.put("at", e.getAt());
        node.put("type", e.getType() == null ? null : e.getType().apiValue());
        putIfSet(node, "repo", e.getRepo());
        if (e.getPullRequest() != null) {
            node.put("pull_request", e.getPullRequest());
        }
        putIfSet(node, "story_key", e.getStoryKey());
        putIfSet(node, "head_sha", e.getHeadSha());
        putIfSet(node, "actor", e.getActor());
        putIfSet(node, "outcome", e.getOutcome());
        putIfSet(node, "summary", e.getSummary());
        putIfSet(node, "reason", e.getReason());
        putIfSet(node, "run_id", e.getRunId());
        return JSON.writeValueAsString(node);
    }

    static AuditEventDto fromJson(JsonNode n) {
        return AuditEventDto.builder()
                .at(n.path("at").asString(null))
                .type(AuditEventType.fromApiValue(n.path("type").asString()))
                .repo(n.path("repo").asString(null))
                .pullRequest(n.path("pull_request").isNumber() ? n.path("pull_request").asInt() : null)
                .storyKey(n.path("story_key").asString(null))
                .headSha(n.path("head_sha").asString(null))
                .actor(n.path("actor").asString(null))
                .outcome(n.path("outcome").asString(null))
                .summary(n.path("summary").asString(null))
                .reason(n.path("reason").asString(null))
                .runId(n.path("run_id").asString(null))
                .build();
    }

    private static void putIfSet(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }
}
