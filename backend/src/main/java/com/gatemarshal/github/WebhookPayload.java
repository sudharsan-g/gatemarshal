package com.gatemarshal.github;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Read-only view of one GitHub webhook body. Each value GateMarshal needs has its own getter,
 * so callers never deal with JSON paths. Missing fields come back as null, 0 or false.
 */
public class WebhookPayload {

    private final JsonNode root;

    public WebhookPayload(JsonNode root) {
        this.root = root;
    }

    // ---- common to every event ----

    /** What happened, e.g. "opened", "closed", "created", "requested_action". */
    public String getAction() {
        return text(root, "action");
    }

    public String getRepoOwner() {
        return text(root.path("repository").path("owner"), "login");
    }

    public String getRepoName() {
        return text(root.path("repository"), "name");
    }

    /** The App installation that received the event; needed to act on the repo (T13). */
    public long getInstallationId() {
        return root.path("installation").path("id").asLong();
    }

    public String getSenderLogin() {
        return text(root.path("sender"), "login");
    }

    public String getSenderType() {
        return text(root.path("sender"), "type");
    }

    // ---- pull_request ----

    public int getPullRequestNumber() {
        return pullRequest().path("number").asInt();
    }

    public String getPullRequestTitle() {
        return text(pullRequest(), "title");
    }

    public String getPullRequestBody() {
        return text(pullRequest(), "body");
    }

    /** Branch the PR comes from, e.g. "story/payment-retry-limit". */
    public String getHeadRef() {
        return text(pullRequest().path("head"), "ref");
    }

    /** Commit the PR currently points at: the one to check. */
    public String getHeadSha() {
        return text(pullRequest().path("head"), "sha");
    }

    /** Branch the PR merges into, usually "main". */
    public String getBaseRef() {
        return text(pullRequest().path("base"), "ref");
    }

    public boolean isDraft() {
        return pullRequest().path("draft").asBoolean(false);
    }

    public boolean isMerged() {
        return pullRequest().path("merged").asBoolean(false);
    }

    public String getMergeCommitSha() {
        return text(pullRequest(), "merge_commit_sha");
    }

    /** Names of the labels on the pull request, e.g. ["no-story"]. */
    public List<String> getPullRequestLabels() {
        List<String> names = new ArrayList<>();
        for (JsonNode label : pullRequest().path("labels")) {
            String name = text(label, "name");
            if (name != null) {
                names.add(name);
            }
        }
        return List.copyOf(names);
    }

    /** The label a {@code labeled} or {@code unlabeled} event added or removed; null for other actions. */
    public String getChangedLabelName() {
        return text(root.path("label"), "name");
    }

    public String getPullRequestAuthorLogin() {
        return text(pullRequest().path("user"), "login");
    }

    public String getPullRequestAuthorType() {
        return text(pullRequest().path("user"), "type");
    }

    // ---- installation, installation_repositories ----

    /**
     * The repositories an installation event adds: all of them for {@code installation.created},
     * the new ones for {@code installation_repositories.added}. Full names, e.g. "acme/payment-service".
     */
    public java.util.List<String> getInstalledRepositories() {
        java.util.List<String> names = new java.util.ArrayList<>();
        JsonNode list = root.has("repositories_added") ? root.path("repositories_added") : root.path("repositories");
        for (JsonNode r : list) {
            String name = text(r, "full_name");
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    // ---- issue_comment ----

    /** Number of the issue or PR the comment is on. */
    public int getIssueNumber() {
        return root.path("issue").path("number").asInt();
    }

    /** GitHub treats PRs as issues; a comment is on a PR when the issue carries a pull_request link. */
    public boolean isCommentOnPullRequest() {
        return !root.path("issue").path("pull_request").isMissingNode();
    }

    public long getCommentId() {
        return root.path("comment").path("id").asLong();
    }

    public String getCommentBody() {
        return text(root.path("comment"), "body");
    }

    public String getCommentAuthorLogin() {
        return text(root.path("comment").path("user"), "login");
    }

    public String getCommentAuthorType() {
        return text(root.path("comment").path("user"), "type");
    }

    // ---- check_run ----

    public long getCheckRunId() {
        return checkRun().path("id").asLong();
    }

    /** ID of the GitHub App that owns the check run; ours is GITHUB_APP_ID. */
    public long getCheckRunAppId() {
        return checkRun().path("app").path("id").asLong();
    }

    public String getCheckRunHeadSha() {
        return text(checkRun(), "head_sha");
    }

    /** Which check run button was clicked, e.g. "accept". Null for a plain re-run. */
    public String getRequestedActionIdentifier() {
        return text(root.path("requested_action"), "identifier");
    }

    public List<Integer> getCheckRunPullRequestNumbers() {
        List<Integer> numbers = new ArrayList<>();
        for (JsonNode pr : checkRun().path("pull_requests")) {
            numbers.add(pr.path("number").asInt());
        }
        return List.copyOf(numbers);
    }

    // ---- check_suite ("Re-run all checks", T42) ----

    public long getCheckSuiteAppId() {
        return root.path("check_suite").path("app").path("id").asLong();
    }

    public String getCheckSuiteHeadSha() {
        return text(root.path("check_suite"), "head_sha");
    }

    public List<Integer> getCheckSuitePullRequestNumbers() {
        List<Integer> numbers = new ArrayList<>();
        for (JsonNode pr : root.path("check_suite").path("pull_requests")) {
            numbers.add(pr.path("number").asInt());
        }
        return List.copyOf(numbers);
    }

    // ---- helpers ----

    private JsonNode pullRequest() {
        return root.path("pull_request");
    }

    private JsonNode checkRun() {
        return root.path("check_run");
    }

    /** Text value of a field, or null when it is missing or JSON null. */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }
}
