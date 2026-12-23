package com.gatemarshal.github;

import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.event.CheckRunActionEvent;
import com.gatemarshal.github.event.GateMarshalEventHandler;
import com.gatemarshal.github.event.PullRequestCommentEvent;
import com.gatemarshal.github.event.PullRequestEvent;

import tools.jackson.databind.JsonNode;

/**
 * Decides what a webhook means for GateMarshal. Returns the work to run, or why the event is ignored.
 * It does no slow work itself, so the controller can answer GitHub within its 10-second limit.
 */
@Component
public class WebhookDispatcher {

    static final String COMMAND_PREFIX = "/gatemarshal";

    private static final Set<String> RECHECK_ACTIONS =
            Set.of("opened", "reopened", "synchronize", "ready_for_review", "edited");

    private final WebhookPayloadParser parser;
    private final GateMarshalEventHandler handler;
    private final long appId;

    public WebhookDispatcher(WebhookPayloadParser parser, GateMarshalEventHandler handler,
            @Value("${gatemarshal.github.app-id:}") String appId) {
        this.parser = parser;
        this.handler = handler;
        this.appId = appId == null || appId.isBlank() ? 0L : Long.parseLong(appId.trim());
    }

    /** The outcome of routing one delivery: work to run, or the reason it is ignored. */
    public record Route(String description, Runnable work) {

        static Route run(String description, Runnable work) {
            return new Route(description, work);
        }

        static Route ignore(String reason) {
            return new Route(reason, null);
        }

        public boolean ignored() {
            return work == null;
        }
    }

    public Route route(String event, String deliveryId, JsonNode payload) {
        if (event == null) {
            return Route.ignore("no X-GitHub-Event header");
        }
        return switch (event) {
            case "pull_request" -> pullRequest(deliveryId, payload);
            case "issue_comment" -> issueComment(deliveryId, payload);
            case "check_run" -> checkRun(deliveryId, payload);
            case "ping", "installation", "installation_repositories" -> Route.ignore(event + ": nothing to do");
            default -> Route.ignore("event '" + event + "' not handled");
        };
    }

    private Route pullRequest(String deliveryId, JsonNode payload) {
        PullRequestEvent pr = parser.pullRequest(deliveryId, payload);
        String where = pr.repo().fullName() + "#" + pr.number();
        if ("closed".equals(pr.action())) {
            return pr.merged()
                    ? Route.run("merged " + where, () -> handler.onPullRequestMerged(pr))
                    : Route.ignore("closed without merge " + where);
        }
        if (RECHECK_ACTIONS.contains(pr.action())) {
            return Route.run("check " + where + " (" + pr.action() + ")", () -> handler.onPullRequestUpdated(pr));
        }
        return Route.ignore("pull_request." + pr.action() + " " + where);
    }

    private Route issueComment(String deliveryId, JsonNode payload) {
        if (!"created".equals(WebhookPayloadParser.text(payload, "action"))) {
            return Route.ignore("comment edited or deleted");
        }
        if (payload.path("issue").path("pull_request").isMissingNode()) {
            return Route.ignore("comment on an issue, not a pull request");
        }
        PullRequestCommentEvent c = parser.pullRequestComment(deliveryId, payload);
        String body = c.body() == null ? "" : c.body().strip();
        if (!body.toLowerCase(Locale.ROOT).startsWith(COMMAND_PREFIX)) {
            return Route.ignore("comment is not a GateMarshal command");
        }
        if (c.commenter().isBot()) {
            // Bots and AI agents cannot drive GateMarshal; this also stops GateMarshal reacting to itself.
            return Route.ignore("command from bot account " + c.commenter().login() + " ignored");
        }
        String where = c.repo().fullName() + "#" + c.pullRequestNumber();
        return Route.run("command on " + where + " by " + c.commenter().login(), () -> handler.onCommand(c));
    }

    private Route checkRun(String deliveryId, JsonNode payload) {
        String action = WebhookPayloadParser.text(payload, "action");
        if (!"requested_action".equals(action) && !"rerequested".equals(action)) {
            return Route.ignore("check_run." + action);
        }
        long runAppId = payload.path("check_run").path("app").path("id").asLong();
        if (appId == 0L || runAppId != appId) {
            return Route.ignore("check_run." + action + " for another app (" + runAppId + ")");
        }
        CheckRunActionEvent run = parser.checkRunAction(deliveryId, payload);
        if ("rerequested".equals(action)) {
            return Route.run("re-check " + run.repo().fullName() + " at " + run.headSha(),
                    () -> handler.onRecheckRequested(run));
        }
        return Route.run("check run button '" + run.actionIdentifier() + "' by " + run.sender().login(),
                () -> handler.onCheckRunAction(run));
    }
}
