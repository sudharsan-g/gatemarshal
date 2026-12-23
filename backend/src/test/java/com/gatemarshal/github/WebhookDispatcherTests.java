package com.gatemarshal.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import com.gatemarshal.github.WebhookDispatcher.Route;
import com.gatemarshal.github.event.CheckRunActionEvent;
import com.gatemarshal.github.event.GateMarshalEventHandler;
import com.gatemarshal.github.event.PullRequestCommentEvent;
import com.gatemarshal.github.event.PullRequestEvent;

class WebhookDispatcherTests {

    private GateMarshalEventHandler handler;
    private WebhookDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        handler = mock(GateMarshalEventHandler.class);
        dispatcher = new WebhookDispatcher(new WebhookPayloadParser(), handler, "6026569");
    }

    private Route route(String event, String fixture) {
        return dispatcher.route(event, "d-1", Fixtures.json(fixture));
    }

    @Test
    void openedPullRequestIsCheckedWithParsedFields() {
        Route r = route("pull_request", "pull_request_opened.json");
        assertThat(r.ignored()).isFalse();
        r.work().run();

        ArgumentCaptor<PullRequestEvent> captor = ArgumentCaptor.forClass(PullRequestEvent.class);
        verify(handler).onPullRequestUpdated(captor.capture());
        PullRequestEvent e = captor.getValue();
        assertThat(e.repo().fullName()).isEqualTo("sudharsan-g/payment-service");
        assertThat(e.repo().installationId()).isEqualTo(99887766L);
        assertThat(e.number()).isEqualTo(7);
        assertThat(e.title()).isEqualTo("PAY-118: limit payment retries to 3");
        assertThat(e.headRef()).isEqualTo("story/payment-retry-limit");
        assertThat(e.headSha()).isEqualTo("abc123");
        assertThat(e.baseRef()).isEqualTo("main");
        assertThat(e.author().login()).isEqualTo("dev-one");
        assertThat(e.deliveryId()).isEqualTo("d-1");
    }

    @Test
    void newCommitsTriggerRecheck() {
        route("pull_request", "pull_request_synchronize.json").work().run();
        verify(handler).onPullRequestUpdated(any());
    }

    @Test
    void mergedPullRequestGoesToLedger() {
        route("pull_request", "pull_request_closed_merged.json").work().run();
        ArgumentCaptor<PullRequestEvent> captor = ArgumentCaptor.forClass(PullRequestEvent.class);
        verify(handler).onPullRequestMerged(captor.capture());
        assertThat(captor.getValue().mergeCommitSha()).isEqualTo("m3rg3d");
    }

    @Test
    void humanCommandIsRouted() {
        route("issue_comment", "issue_comment_command.json").work().run();
        ArgumentCaptor<PullRequestCommentEvent> captor = ArgumentCaptor.forClass(PullRequestCommentEvent.class);
        verify(handler).onCommand(captor.capture());
        assertThat(captor.getValue().pullRequestNumber()).isEqualTo(7);
        assertThat(captor.getValue().commenter().login()).isEqualTo("tech-lead");
        assertThat(captor.getValue().body()).startsWith("/gatemarshal accept");
    }

    @Test
    void checkRunButtonIsRouted() {
        route("check_run", "check_run_requested_action.json").work().run();
        ArgumentCaptor<CheckRunActionEvent> captor = ArgumentCaptor.forClass(CheckRunActionEvent.class);
        verify(handler).onCheckRunAction(captor.capture());
        CheckRunActionEvent e = captor.getValue();
        assertThat(e.actionIdentifier()).isEqualTo("accept");
        assertThat(e.checkRunId()).isEqualTo(4242L);
        assertThat(e.pullRequestNumbers()).containsExactly(7);
        assertThat(e.sender().login()).isEqualTo("tech-lead");
    }

    @Test
    void rerunOfOurCheckTriggersRecheck() {
        route("check_run", "check_run_rerequested.json").work().run();
        verify(handler).onRecheckRequested(any());
    }

    @ParameterizedTest
    @CsvSource({
        "pull_request,  pull_request_closed_unmerged.json",
        "pull_request,  pull_request_labeled.json",
        "issue_comment, issue_comment_command_bot.json",
        "issue_comment, issue_comment_plain.json",
        "issue_comment, issue_comment_on_issue.json",
        "issue_comment, issue_comment_edited.json",
        "check_run,     check_run_other_app.json",
        "check_run,     check_run_completed.json",
        "ping,          ping.json",
        "installation,  ping.json",
        "push,          ping.json",
    })
    void irrelevantEventsAreIgnored(String event, String fixture) {
        Route r = route(event, fixture);
        assertThat(r.ignored()).as(r.description()).isTrue();
        verifyNoInteractions(handler);
    }

    @Test
    void checkRunActionsAreIgnoredWhenAppIdIsNotConfigured() {
        WebhookDispatcher noAppId = new WebhookDispatcher(new WebhookPayloadParser(), handler, "");
        assertThat(noAppId.route("check_run", "d-1", Fixtures.json("check_run_requested_action.json")).ignored()).isTrue();
    }

    @Test
    void missingEventHeaderIsIgnored() {
        assertThat(dispatcher.route(null, "d-1", Fixtures.json("ping.json")).ignored()).isTrue();
    }
}
