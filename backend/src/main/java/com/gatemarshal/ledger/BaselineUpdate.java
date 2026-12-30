package com.gatemarshal.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.gatemarshal.baseline.BaselineDto;
import com.gatemarshal.baseline.BaselineRuleDto;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Puts a service's day-one baseline in the ledger (T39): the service, and each rule read from its
 * code as awaiting confirmation, so drift checks use none of them until the tech lead confirms them
 * on the baseline issue. Reading a service again replaces the rules still waiting and keeps the
 * confirmed ones. A service with history from merged PRs is not read again. Pure, like {@link LedgerUpdate}.
 */
public final class BaselineUpdate {

    static final String SOURCE = "baseline";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BaselineUpdate() {
    }

    /** The baseline to record. */
    @Value
    @Builder
    public static class Input {
        BaselineDto baseline;
        /** The issue where the tech lead confirms the rules. */
        String issueUrl;
        /** From .gatemarshal.yml, as "@login" mentions; empty when it lists nobody. */
        @Singular
        List<String> techLeads;
        LocalDate on;
    }

    /** The change to commit, or why there is none. */
    @Value
    @Builder
    public static class Outcome {
        LedgerChangeDto change;
        String problem;
        /** The rules still waiting for confirmation after this read, in order. */
        @Singular
        List<String> waitingRules;
        /** Rules confirmed earlier and kept as they are. */
        @Singular
        List<String> keptRules;
    }

    /** Whether the service can be read: null if so, else why not. */
    public static String refusal(String ledgerJson, String service) {
        JsonNode index = JSON.readTree(ledgerJson);
        JsonNode entry = LedgerRenderer.findService(index.path("services"), service);
        if (entry == null) {
            return null;
        }
        if (!entry.path("baseline").isObject()) {
            return service + " is already in the ledger, with rules recorded from merged PRs since its baseline, so it is not "
                    + "read again: its rules change only through checked PRs.";
        }
        for (JsonNode story : index.path("stories")) {
            if (service.equals(LedgerRenderer.text(story, "service"))) {
                return service + " has merged PRs in the ledger since its baseline, so it is not read again: its rules change "
                        + "only through checked PRs.";
            }
        }
        return null;
    }

    /** Rule keys already in the ledger, other than this service's baseline rules still waiting (those are replaced). */
    public static java.util.Set<String> takenKeys(String ledgerJson, String service) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (JsonNode r : JSON.readTree(ledgerJson).path("rules")) {
            if (!isWaitingBaselineRule(r, service)) {
                keys.add(LedgerRenderer.text(r, "key"));
            }
        }
        return keys;
    }

    /** The ledger's services other than this one, with their summaries, for contracts. */
    public static java.util.Map<String, String> otherServices(String ledgerJson, String service) {
        java.util.Map<String, String> others = new java.util.LinkedHashMap<>();
        for (JsonNode s : JSON.readTree(ledgerJson).path("services")) {
            String name = LedgerRenderer.text(s, "name");
            if (name != null && !name.equals(service)) {
                others.put(name, LedgerRenderer.text(s, "summary"));
            }
        }
        return others;
    }

    public static Outcome apply(String ledgerJson, Input in) {
        BaselineDto b = in.getBaseline();
        String refused = refusal(ledgerJson, b.getService());
        if (refused != null) {
            return Outcome.builder().problem(refused).build();
        }
        ObjectNode index = (ObjectNode) JSON.readTree(ledgerJson);
        ArrayNode services = index.has("services") ? (ArrayNode) index.path("services") : index.putArray("services");
        ArrayNode rules = index.has("rules") ? (ArrayNode) index.path("rules") : index.putArray("rules");
        if (!index.has("stories")) {
            index.putArray("stories");
        }

        ObjectNode service = (ObjectNode) LedgerRenderer.findService(services, b.getService());
        if (service == null) {
            service = services.addObject().put("name", b.getService());
            service.putNull("squad");
            service.put("tech_lead", in.getTechLeads().isEmpty() ? null : String.join(", ", in.getTechLeads()));
            service.putArray("rules");
            service.putArray("stories");
            service.put("node", "services/" + b.getService() + ".md");
        }
        service.put("summary", b.getSummary()).put("head", b.getCommit());
        service.putObject("baseline").put("read_on", in.getOn().toString()).put("commit", b.getCommit())
                .put("issue_url", in.getIssueUrl()).put("files_read", b.getFilesRead());

        LedgerChangeDto.LedgerChangeDtoBuilder change = LedgerChangeDto.builder();
        Outcome.OutcomeBuilder out = Outcome.builder();
        // Rules still waiting from an earlier read go; confirmed ones stay as they are.
        List<String> stale = new ArrayList<>();
        for (JsonNode r : rules) {
            if (isWaitingBaselineRule(r, b.getService())) {
                stale.add(LedgerRenderer.text(r, "key"));
            } else if (SOURCE.equals(LedgerRenderer.text(r, "source")) && b.getService().equals(LedgerRenderer.text(r, "service"))) {
                out.keptRule(LedgerRenderer.text(r, "key"));
            }
        }
        for (int i = rules.size() - 1; i >= 0; i--) {
            if (stale.contains(LedgerRenderer.text(rules.get(i), "key"))) {
                rules.remove(i);
            }
        }

        List<ObjectNode> added = new ArrayList<>();
        for (BaselineRuleDto r : b.getRules()) {
            ObjectNode rule = rules.addObject().put("key", r.getKey()).put("statement", r.getStatement())
                    .put("service", b.getService());
            ArrayNode binds = rule.putArray("services");
            r.getServices().forEach(binds::add);
            rule.put("status", RuleMatcher.AWAITING).put("source", SOURCE);
            String url = b.getRepoUrl() + "/blob/" + b.getCommit() + "/" + r.getFile() + "#L" + r.getStartLine()
                    + (r.getEndLine() > r.getStartLine() ? "-L" + r.getEndLine() : "");
            rule.putObject("code_ref").put("file", r.getFile()).put("start_line", r.getStartLine()).put("end_line", r.getEndLine())
                    .put("commit", b.getCommit()).put("url", url);
            rule.putArray("timeline").addObject().put("baseline", in.getOn().toString()).put("statement", r.getStatement())
                    .put("status", RuleMatcher.AWAITING);
            added.add(rule);
            out.waitingRule(r.getKey());
        }
        LedgerUpdate.refreshRules(service, rules);

        for (int i = 0; i < added.size(); i++) {
            change.file("rules/" + b.getRules().get(i).getKey() + ".md",
                    LedgerRenderer.rule(index, added.get(i), b.getRules().get(i).getSnippet()));
        }
        for (String key : stale) {
            if (b.getRules().stream().noneMatch(r -> r.getKey().equals(key))) {
                change.file("rules/" + key + ".md", "# " + key + "\n\n**Not found again** when " + b.getService()
                        + "'s baseline was read on " + in.getOn() + ": the rule was never confirmed and is no longer in the ledger.\n");
            }
        }
        change.file(LedgerRenderer.text(service, "node"), LedgerRenderer.service(index, service));
        change.file("ledger.json", PythonJson.write(index));
        int n = b.getRules().size();
        change.message(b.getService() + ": baseline read from " + b.getCommit().substring(0, 7) + ", " + n
                + (n == 1 ? " rule" : " rules") + " awaiting confirmation");
        change.awaitingRules(out.build().getWaitingRules());
        return out.change(change.build()).build();
    }

    private static boolean isWaitingBaselineRule(JsonNode r, String service) {
        return SOURCE.equals(LedgerRenderer.text(r, "source")) && service.equals(LedgerRenderer.text(r, "service"))
                && RuleMatcher.AWAITING.equals(LedgerRenderer.text(r, "status"));
    }
}
