package com.gatemarshal.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditLogTests {

    private final Clock clock = Clock.fixed(Instant.parse("2027-01-11T09:30:00Z"), ZoneOffset.UTC);

    private static AuditEventDto accept(int pr, String who) {
        return AuditEventDto.builder().type(AuditEventType.ACCEPT).repo("sudharsan-g/payment-service").pullRequest(pr)
                .storyKey("PAY-12").actor(who).summary("Drift 2 accepted").reason("support finds payments by order number").build();
    }

    @Test
    void eventsAreAppendedAsJsonLinesAndReadBackNewestFirst(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("audit/audit.jsonl");
        AuditLog log = new AuditLog(file.toString(), clock);

        log.record(accept(11, "tech-lead"));
        log.record(AuditEventDto.builder().type(AuditEventType.APPROVAL_REFUSED).repo("sudharsan-g/payment-service")
                .pullRequest(11).actor("copilot").outcome("refused").reason("GateMarshal does not take approvals from bots or AI agents.")
                .build());

        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo("{\"at\":\"2027-01-11T09:30:00Z\",\"type\":\"accept\",\"repo\":\"sudharsan-g/payment-service\","
                + "\"pull_request\":11,\"story_key\":\"PAY-12\",\"actor\":\"tech-lead\",\"summary\":\"Drift 2 accepted\","
                + "\"reason\":\"support finds payments by order number\"}");

        // A new log on the same file (a restart) still has every event.
        List<AuditEventDto> read = new AuditLog(file.toString(), clock).recent(null, null, null, 10);
        assertThat(read).extracting(AuditEventDto::getType).containsExactly(AuditEventType.APPROVAL_REFUSED, AuditEventType.ACCEPT);
        assertThat(read.get(1)).isEqualTo(accept(11, "tech-lead").toBuilder().at("2027-01-11T09:30:00Z").build());
    }

    @Test
    void filtersAndLimitNarrowTheList() {
        AuditLog log = AuditLog.inMemory(clock);
        log.record(accept(11, "a"));
        log.record(accept(12, "b"));
        log.record(accept(12, "c"));
        log.record(AuditEventDto.builder().type(AuditEventType.CHECK).repo("sudharsan-g/refund-service").pullRequest(12).build());

        assertThat(log.recent("sudharsan-g/payment-service", 12, null, 10)).extracting(AuditEventDto::getActor).containsExactly("c", "b");
        assertThat(log.recent(null, null, AuditEventType.CHECK, 10)).extracting(AuditEventDto::getRepo)
                .containsExactly("sudharsan-g/refund-service");
        assertThat(log.recent(null, null, null, 2)).hasSize(2);
        assertThat(log.recent(null, null, null, 0)).hasSize(1);
    }

    @Test
    void anUnreadableLineIsSkippedAndAnUnwritableFileDoesNotThrow(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("audit.jsonl");
        Files.writeString(file, "not json\n\n{\"at\":\"t\",\"type\":\"rerun\",\"actor\":\"tech-lead\"}\n");
        assertThat(new AuditLog(file.toString(), clock).recent(null, null, null, 10)).singleElement()
                .extracting(AuditEventDto::getActor).isEqualTo("tech-lead");

        // A directory where the file should be: the write is logged, not thrown.
        new AuditLog(dir.toString(), clock).record(accept(1, "x"));
    }

    @Test
    void aRunIsSavedInItsOwnFileAndListedPerPullRequest(@TempDir Path dir) throws Exception {
        AuditLog log = new AuditLog(dir.resolve("audit.jsonl").toString(), clock);
        tools.jackson.databind.JsonNode answer = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree("{\"verdict\":\"drift\",\"drifts\":[]}");

        String id = log.saveRun(CheckRunRecordDto.builder().repo("sudharsan-g/payment-service").pullRequest(11)
                .storyKey("PAY-12").headSha("4d867dbcafe").engine("samples").system("You are GateMarshal's drift checker.")
                .user("<ledger_rules>\n[]\n</ledger_rules>").answer(answer).posted(answer).build());
        String failed = log.saveRun(CheckRunRecordDto.builder().repo("sudharsan-g/payment-service").pullRequest(12)
                .headSha("aaaaaaa").user("<ledger_rules>").error("ClaudeException: no usable answer").build());

        assertThat(id).isEqualTo("20270111T093000000Z-payment-service-11-4d867db");
        assertThat(dir.resolve("runs/" + id + ".json")).exists();
        CheckRunRecordDto read = new AuditLog(dir.resolve("audit.jsonl").toString(), clock).findRun(id).orElseThrow();
        assertThat(read.getUser()).isEqualTo("<ledger_rules>\n[]\n</ledger_rules>");
        assertThat(read.getVerdict()).isEqualTo("drift");
        assertThat(read.getAt()).isEqualTo("2027-01-11T09:30:00Z");

        assertThat(log.runs("sudharsan-g/payment-service", 11, 10)).singleElement().satisfies(r -> {
            assertThat(r.getId()).isEqualTo(id);
            assertThat(r.getUser()).isNull();
            assertThat(r.getSystem()).isNull();
        });
        assertThat(log.runs(null, 12, 10)).singleElement().extracting(CheckRunRecordDto::getError)
                .isEqualTo("ClaudeException: no usable answer");
        assertThat(failed).endsWith("-payment-service-12-aaaaaaa");
        // Ids outside the runs folder are not served.
        assertThat(log.findRun("../audit")).isEmpty();
        assertThat(log.findRun("missing")).isEmpty();
    }

    @Test
    void eventTypesUseLowerCaseNames() {
        assertThat(AuditEventType.APPROVAL_REFUSED.apiValue()).isEqualTo("approval_refused");
        assertThat(AuditEventType.fromApiValue("rule_dropped")).isEqualTo(AuditEventType.RULE_DROPPED);
    }
}
