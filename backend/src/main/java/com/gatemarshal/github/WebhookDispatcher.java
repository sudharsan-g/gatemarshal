package com.gatemarshal.github;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.dto.RepoRefDto;
import com.gatemarshal.github.handler.GateMarshalEventHandler;
import com.gatemarshal.story.StoryPolicy;

/**
 * Decides what a webhook means for GateMarshal: the work to run, or why the event is ignored.
 * It does no slow work itself, so the controller can answer GitHub within its 10-second limit.
 */
@Component
public class WebhookDispatcher {

    static final String COMMAND_PREFIX = "/gatemarshal";

    private static final Set<String> RECHECK_ACTIONS =
            Set.of("opened", "reopened", "synchronize", "ready_for_review", "edited");

    private final WebhookEventMapper mapper;
    private final GateMarshalEventHandler handler;
    private final long appId;

    public WebhookDispatcher(WebhookEventMapper mapper, GateMarshalEventHandler handler,
            @Value("${gatemarshal.github.app-id:}") String appId) {
        this.mapper = mapper;
        this.handler = handler;
        this.appId = appId == null || appId.isBlank() ? 0L : Long.parseLong(appId.trim());
    }

    public WebhookRoute route(String event, String deliveryId, WebhookPayload payload) {
        if (event == null) {
            return WebhookRoute.builder().description("no X-GitHub-Event header").build();
        }
        return switch (event) {
            case "pull_request" -> routePullRequest(deliveryId, payload);
            case "issue_comment" -> routeIssueComment(deliveryId, payload);
            case "check_run" -> routeCheckRun(deliveryId, payload);
            case "check_suite" -> routeCheckSuite(deliveryId, payload);
            case "installation", "installation_repositories" -> routeInstallation(event, payload);
            case "ping" -> WebhookRoute.builder().description(event + ": nothing to do").build();
            default -> WebhookRoute.builder().description("event '" + event + "' not handled").build();
        };
    }

    private WebhookRoute routePullRequest(String deliveryId, WebhookPayload payload) {
        PullRequestEventDto pr = mapper.toPullRequestEvent(deliveryId, payload);
        String where = pr.getRepo().getFullName() + "#" + pr.getNumber();

        if ("closed".equals(pr.getAction())) {
            if (!pr.isMerged()) {
                return WebhookRoute.builder().description("closed without merge " + where).build();
            }
            return WebhookRoute.builder()
                    .description("merged " + where)
                    .work(() -> handler.onPullRequestMerged(pr))
                    .build();
        }
        boolean noStoryLabelChanged = ("labeled".equals(pr.getAction()) || "unlabeled".equals(pr.getAction()))
                && StoryPolicy.NO_STORY_LABEL.equalsIgnoreCase(pr.getChangedLabel());
        if (RECHECK_ACTIONS.contains(pr.getAction()) || noStoryLabelChanged) {
            return WebhookRoute.builder()
                    .description("check " + where + " (" + pr.getAction() + ")")
                    .work(() -> handler.onPullRequestUpdated(pr))
                    .build();
        }
        return WebhookRoute.builder().description("pull_request." + pr.getAction() + " " + where).build();
    }

    private WebhookRoute routeIssueComment(String deliveryId, WebhookPayload payload) {
        if (!"created".equals(payload.getAction())) {
            return WebhookRoute.builder().description("comment edited or deleted").build();
        }
        PullRequestCommentEventDto comment = mapper.toPullRequestCommentEvent(deliveryId, payload);
        if (!isGateMarshalCommand(comment.getBody())) {
            return WebhookRoute.builder().description("comment is not a GateMarshal command").build();
        }
        boolean onIssue = !payload.isCommentOnPullRequest();
        if (comment.getCommenter().isBot()) {
            // Bots and AI agents cannot drive GateMarshal; this also stops GateMarshal reacting to itself.
            return WebhookRoute.builder()
                    .description("command from bot account " + comment.getCommenter().getLogin() + " ignored")
                    .build();
        }
        return WebhookRoute.builder()
                .description("command on " + (onIssue ? "issue " : "") + comment.getRepo().getFullName() + "#"
                        + comment.getPullRequestNumber() + " by " + comment.getCommenter().getLogin())
                .work(onIssue ? () -> handler.onIssueCommand(comment) : () -> handler.onCommand(comment))
                .build();
    }

    /** The App was installed on repos, or repos were added to it: read each one's baseline (T39). */
    private WebhookRoute routeInstallation(String event, WebhookPayload payload) {
        boolean adds = "installation".equals(event) ? "created".equals(payload.getAction()) : "added".equals(payload.getAction());
        List<RepoRefDto> repos = adds ? mapper.toInstalledRepos(payload) : List.of();
        if (repos.isEmpty()) {
            return WebhookRoute.builder().description(event + "." + payload.getAction() + ": nothing to do").build();
        }
        return WebhookRoute.builder()
                .description(event + "." + payload.getAction() + ": baseline for "
                        + String.join(", ", repos.stream().map(RepoRefDto::getFullName).toList()))
                .work(() -> handler.onRepositoriesInstalled(repos))
                .build();
    }

    private WebhookRoute routeCheckRun(String deliveryId, WebhookPayload payload) {
        String action = payload.getAction();
        boolean buttonClicked = "requested_action".equals(action);
        boolean rerunClicked = "rerequested".equals(action);
        if (!buttonClicked && !rerunClicked) {
            return WebhookRoute.builder().description("check_run." + action).build();
        }
        if (appId == 0L || payload.getCheckRunAppId() != appId) {
            return WebhookRoute.builder()
                    .description("check_run." + action + " for another app (" + payload.getCheckRunAppId() + ")")
                    .build();
        }

        CheckRunActionEventDto run = mapper.toCheckRunActionEvent(deliveryId, payload);
        if (rerunClicked) {
            return WebhookRoute.builder()
                    .description("re-check " + run.getRepo().getFullName() + " at " + run.getHeadSha())
                    .work(() -> handler.onRecheckRequested(run))
                    .build();
        }
        return WebhookRoute.builder()
                .description("check run button '" + run.getActionIdentifier() + "' by " + run.getSender().getLogin())
                .work(() -> handler.onCheckRunAction(run))
                .build();
    }

    /** "Re-run all checks" on a commit sends a check_suite event, not a check_run one (T42). */
    private WebhookRoute routeCheckSuite(String deliveryId, WebhookPayload payload) {
        String action = payload.getAction();
        if (!"rerequested".equals(action)) {
            return WebhookRoute.builder().description("check_suite." + action).build();
        }
        if (appId == 0L || payload.getCheckSuiteAppId() != appId) {
            return WebhookRoute.builder()
                    .description("check_suite.rerequested for another app (" + payload.getCheckSuiteAppId() + ")")
                    .build();
        }
        CheckRunActionEventDto run = mapper.toCheckSuiteRerunEvent(deliveryId, payload);
        return WebhookRoute.builder()
                .description("re-check all " + run.getRepo().getFullName() + " at " + run.getHeadSha())
                .work(() -> handler.onRecheckRequested(run))
                .build();
    }

    private static boolean isGateMarshalCommand(String body) {
        return body != null && body.strip().toLowerCase(Locale.ROOT).startsWith(COMMAND_PREFIX);
    }
}
