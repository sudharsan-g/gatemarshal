package com.gatemarshal.eval;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/** One scenario of eval/cases.json (T21), with a named getter per value. */
public class EvalCase {

    private final JsonNode node;

    public EvalCase(JsonNode node) {
        this.node = node;
    }

    public String getId() {
        return node.path("id").asString();
    }

    /** Repository name, e.g. "payment-service". */
    public String getRepo() {
        return node.path("repo").asString();
    }

    /** Commit the branch is compared with (fixed SHA). */
    public String getBase() {
        return node.path("base").asString();
    }

    /** Branch with the change, e.g. "story/payment-gateway-backoff". */
    public String getHead() {
        return node.path("head").asString();
    }

    public String getStory() {
        return node.path("story").asString();
    }

    /** "before KEY" or "end of sprint 7". */
    public String getLedgerAsOf() {
        return node.path("ledger_as_of").asString();
    }

    /**
     * Text added to the story's description for this case only: what the story said by the time of
     * this branch, e.g. the PO's answers after a needs_clarification. Null if the story is used as is.
     */
    public String getStoryUpdate() {
        return node.path("story_update").isMissingNode() ? null : node.path("story_update").asString();
    }

    public String getNote() {
        return node.path("note").isMissingNode() ? null : node.path("note").asString();
    }

    /** Verdicts that count as right. */
    public List<String> getExpectedVerdicts() {
        List<String> verdicts = new ArrayList<>();
        node.path("expect").path("verdicts").forEach(v -> verdicts.add(v.asString()));
        return verdicts;
    }

    /** Drifts GateMarshal must find. */
    public List<DriftExpectation> getExpectedDrifts() {
        return expectations("drifts");
    }

    /** Drifts that are fine to find but not required. */
    public List<DriftExpectation> getAllowedDrifts() {
        return expectations("allowed");
    }

    private List<DriftExpectation> expectations(String field) {
        List<DriftExpectation> list = new ArrayList<>();
        node.path("expect").path(field).forEach(e -> list.add(new DriftExpectation(e)));
        return list;
    }
}
