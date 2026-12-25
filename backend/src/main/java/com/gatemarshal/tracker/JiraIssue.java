package com.gatemarshal.tracker;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Read-only view of one issue from Jira's REST API. Each value GateMarshal needs has its own
 * getter, so callers never deal with JSON paths. Missing fields come back as null or empty.
 */
public class JiraIssue {

    private final JsonNode root;
    private final String sprintField;

    public JiraIssue(JsonNode root, String sprintField) {
        this.root = root;
        this.sprintField = sprintField;
    }

    private JsonNode fields() {
        return root.path("fields");
    }

    public String getKey() {
        return text(root, "key");
    }

    public String getSummary() {
        return text(fields(), "summary");
    }

    public String getType() {
        return text(fields().path("issuetype"), "name");
    }

    public String getStatus() {
        return text(fields().path("status"), "name");
    }

    public String getStatusCategory() {
        return text(fields().path("status").path("statusCategory"), "key");
    }

    public String getDescription() {
        return AdfText.toText(fields().path("description"));
    }

    public List<String> getLabels() {
        List<String> labels = new ArrayList<>();
        for (JsonNode label : fields().path("labels")) {
            labels.add(label.asString());
        }
        return labels;
    }

    /** The label naming the epic, e.g. "epic-CHK-12" gives "CHK-12"; null when there is none. */
    public String getEpicKeyFromLabel() {
        for (String label : getLabels()) {
            if (label.startsWith("epic-") && !label.equals("epic-" + getKey())) {
                return label.substring("epic-".length());
            }
        }
        return null;
    }

    /** The parent issue's key when the parent is an epic. */
    public String getParentEpicKey() {
        JsonNode parent = fields().path("parent");
        return "Epic".equals(text(parent.path("fields").path("issuetype"), "name")) ? text(parent, "key") : null;
    }

    public String getParentSummary() {
        return text(fields().path("parent").path("fields"), "summary");
    }

    /** Linked issues that are epics (an epic in another project is linked, not a parent). */
    public List<StorySummaryDto> getLinkedEpics() {
        List<StorySummaryDto> epics = new ArrayList<>();
        for (JsonNode link : fields().path("issuelinks")) {
            JsonNode other = link.has("outwardIssue") ? link.path("outwardIssue") : link.path("inwardIssue");
            if ("Epic".equals(text(other.path("fields").path("issuetype"), "name"))) {
                epics.add(StorySummaryDto.builder()
                        .key(text(other, "key"))
                        .summary(text(other.path("fields"), "summary"))
                        .type("Epic")
                        .build());
            }
        }
        return epics;
    }

    /** The service label, e.g. "payment-service". */
    public String getService() {
        for (String label : getLabels()) {
            if (label.endsWith("-service")) {
                return label;
            }
        }
        return null;
    }

    /** The issue's current sprint: the active one if any, else the most recent. Null when none. */
    public JsonNode getSprint() {
        JsonNode sprints = fields().path(sprintField);
        JsonNode chosen = null;
        for (JsonNode sprint : sprints) {
            if ("active".equals(text(sprint, "state"))) {
                return sprint;
            }
            chosen = sprint;
        }
        return chosen;
    }

    public String getSprintName() {
        JsonNode sprint = getSprint();
        return sprint == null ? null : text(sprint, "name");
    }

    public String getSprintState() {
        JsonNode sprint = getSprint();
        return sprint == null ? null : text(sprint, "state");
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }
}
