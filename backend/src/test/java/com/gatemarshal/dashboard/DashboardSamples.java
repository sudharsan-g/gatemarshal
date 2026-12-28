package com.gatemarshal.dashboard;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import tools.jackson.databind.json.JsonMapper;

/**
 * Writes what each dashboard endpoint returns for a ledger folder, as the dashboard's mock data.
 * Run: ./mvnw test -Dtest=DashboardSamples -Dledger.dir=PATH -Dsamples.dir=../dashboard/src/mock/data
 */
@EnabledIfSystemProperty(named = "ledger.dir", matches = ".+")
class DashboardSamples {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void write() throws IOException {
        Path ledger = Path.of(System.getProperty("ledger.dir"));
        Path out = Path.of(System.getProperty("samples.dir"));
        Files.createDirectories(out.resolve("stories"));
        Files.createDirectories(out.resolve("rules"));
        Files.createDirectories(out.resolve("release-notes"));
        LedgerView view = new LedgerView(Files.readString(ledger.resolve("ledger.json")), path -> {
            try {
                Path file = ledger.resolve(path);
                return Files.exists(file) ? Optional.of(Files.readString(file)) : Optional.empty();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        write(out.resolve("overview.json"), view.overview("sudharsan-g/gatemarshal-ledger", "main"));
        write(out.resolve("graph.json"), view.graph());
        write(out.resolve("stories.json"), view.stories());
        write(out.resolve("rules.json"), view.rules());
        write(out.resolve("drifts.json"), view.drifts());
        write(out.resolve("trends.json"), view.trends());
        for (var s : view.stories()) {
            write(out.resolve("stories/" + s.getKey() + ".json"), view.story(s.getKey()).orElseThrow());
        }
        for (var r : view.rules()) {
            write(out.resolve("rules/" + r.getKey() + ".json"), view.rule(r.getKey()).orElseThrow());
        }
        for (int sprint : view.sprints()) {
            write(out.resolve("release-notes/" + sprint + ".json"), view.releaseNotes(sprint));
        }
    }

    private static void write(Path file, Object value) throws IOException {
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n");
    }
}
