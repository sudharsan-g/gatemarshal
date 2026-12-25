package com.gatemarshal.drift;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Stand-in for Claude until the API key and client (T16) arrive: answers with the sample output in
 * prompts/samples whose story key matches the PR's story (PAY-118, PAY-171, PAY-185). The rest of
 * the flow (check run, PR comment) is the real one.
 */
@Slf4j
@Component
public class SampleDriftChecker implements DriftChecker {

    private final String samplesDir;
    private volatile Map<String, DriftResult> byStoryKey;

    public SampleDriftChecker(@Value("${gatemarshal.drift.samples-dir:prompts/samples}") String samplesDir) {
        this.samplesDir = samplesDir;
    }

    @Override
    public Optional<DriftResult> check(DriftCheckRequestDto request) {
        return Optional.ofNullable(samples().get(request.getStoryKey()));
    }

    @Override
    public String getDescription() {
        return "sample output (Claude is not connected yet)";
    }

    /** Story keys that have a sample, e.g. [PAY-118, PAY-171, PAY-185]. */
    public Set<String> getStoryKeys() {
        return samples().keySet();
    }

    private Map<String, DriftResult> samples() {
        Map<String, DriftResult> loaded = byStoryKey;
        if (loaded == null) {
            synchronized (this) {
                if (byStoryKey == null) {
                    byStoryKey = load(resolveDir());
                }
                loaded = byStoryKey;
            }
        }
        return loaded;
    }

    private Path resolveDir() {
        Path dir = Path.of(samplesDir);
        if (!Files.isDirectory(dir) && !dir.isAbsolute() && Files.isDirectory(Path.of("..").resolve(dir))) {
            dir = Path.of("..").resolve(dir);
        }
        return dir;
    }

    private static Map<String, DriftResult> load(Path dir) {
        Map<String, DriftResult> samples = new TreeMap<>();
        if (!Files.isDirectory(dir)) {
            log.warn("Drift-check samples folder not found: {}", dir.toAbsolutePath().normalize());
            return Collections.unmodifiableMap(samples);
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path file : files) {
                DriftResult result = DriftResult.parse(Files.readString(file, StandardCharsets.UTF_8));
                if (result.getStoryKey() != null) {
                    samples.put(result.getStoryKey(), result);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read drift-check samples in " + dir, e);
        }
        log.info("Drift checks use sample outputs for {} from {}", samples.keySet(), dir.toAbsolutePath().normalize());
        return Collections.unmodifiableMap(samples);
    }
}
