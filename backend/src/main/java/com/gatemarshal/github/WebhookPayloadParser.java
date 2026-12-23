package com.gatemarshal.github;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.gatemarshal.github.event.Actor;
import com.gatemarshal.github.event.CheckRunActionEvent;
import com.gatemarshal.github.event.PullRequestCommentEvent;
import com.gatemarshal.github.event.PullRequestEvent;
import com.gatemarshal.github.event.RepoRef;

import tools.jackson.databind.JsonNode;

/** Turns raw GitHub webhook JSON into the small records GateMarshal works with. */
@Component
public class WebhookPayloadParser {

    public PullRequestEvent pullRequest(String deliveryId, JsonNode p) {
        JsonNode pr = p.path("pull_request");
        return new PullRequestEvent(
                deliveryId,
                text(p, "action"),
                repo(p),
                pr.path("number").asInt(),
                text(pr, "title"),
                text(pr, "body"),
                text(pr.path("head"), "ref"),
                text(pr.path("head"), "sha"),
                text(pr.path("base"), "ref"),
                pr.path("draft").asBoolean(false),
                pr.path("merged").asBoolean(false),
                text(pr, "merge_commit_sha"),
                actor(pr.path("user")),
                actor(p.path("sender")));
    }

    public PullRequestCommentEvent pullRequestComment(String deliveryId, JsonNode p) {
        JsonNode comment = p.path("comment");
        return new PullRequestCommentEvent(
                deliveryId,
                repo(p),
                p.path("issue").path("number").asInt(),
                comment.path("id").asLong(),
                text(comment, "body"),
                actor(comment.path("user")));
    }

    public CheckRunActionEvent checkRunAction(String deliveryId, JsonNode p) {
        JsonNode run = p.path("check_run");
        List<Integer> prs = new ArrayList<>();
        for (JsonNode pr : run.path("pull_requests")) {
            prs.add(pr.path("number").asInt());
        }
        return new CheckRunActionEvent(
                deliveryId,
                text(p, "action"),
                repo(p),
                run.path("id").asLong(),
                text(run, "head_sha"),
                text(p.path("requested_action"), "identifier"),
                List.copyOf(prs),
                actor(p.path("sender")));
    }

    static RepoRef repo(JsonNode p) {
        JsonNode r = p.path("repository");
        return new RepoRef(text(r.path("owner"), "login"), text(r, "name"), p.path("installation").path("id").asLong());
    }

    static Actor actor(JsonNode user) {
        return new Actor(text(user, "login"), text(user, "type"));
    }

    /** Text value of a field, or null when it is missing or JSON null. */
    static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asString();
    }
}
