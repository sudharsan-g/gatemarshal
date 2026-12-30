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

import com.gatemarshal.github.dto.CheckRunActionEventDto;
import com.gatemarshal.github.dto.PullRequestCommentEventDto;
import com.gatemarshal.github.dto.PullRequestEventDto;
import com.gatemarshal.github.handler.GateMarshalEventHandler;

class WebhookDispatcherTests {

    private GateMarshalEventHandler handler;
    private WebhookDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        handler = mock(GateMarshalEventHandler.class);
        dispatcher = new WebhookDispatcher(new WebhookEventMapper(), handler, "6026569");
    }

    private WebhookRoute route(String event, String fixture) {
        return dispatcher.route(event, "d-1", Fixtures.payload(fixture));
    }

    @Test
    void openedPullRequestIsCheckedWithMappedFields() {
        WebhookRoute route = route("pull_request", "pull_request_opened.json");
        assertThat(route.isIgnored()).isFalse();
        route.getWork().run();

        ArgumentCaptor<PullRequestEventDto> captor = ArgumentCaptor.forClass(PullRequestEventDto.class);
        verify(handler).onPullRequestUpdated(captor.capture());
        PullRequestEventDto event = captor.getValue();
        assertThat(event.getRepo().getFullName()).isEqualTo("sudharsan-g/payment-service");
        assertThat(event.getRepo().getInstallationId()).isEqualTo(99887766L);
        assertThat(event.getNumber()).isEqualTo(7);
        assertThat(event.getTitle()).isEqualTo("PAY-118: limit payment retries to 3");
        assertThat(event.getHeadRef()).isEqualTo("story/payment-retry-limit");
        assertThat(event.getHeadSha()).isEqualTo("abc123");
        assertThat(event.getBaseRef()).isEqualTo("main");
        assertThat(event.getAuthor().getLogin()).isEqualTo("dev-one");
        assertThat(event.getDeliveryId()).isEqualTo("d-1");
    }

    @Test
    void newCommitsTriggerRecheck() {
        route("pull_request", "pull_request_synchronize.json").getWork().run();
        verify(handler).onPullRequestUpdated(any());
    }

    @ParameterizedTest
    @CsvSource({"pull_request_labeled_no_story.json, labeled", "pull_request_unlabeled_no_story.json, unlabeled"})
    void addingOrRemovingTheNoStoryLabelTriggersRecheck(String fixture, String action) {
        route("pull_request", fixture).getWork().run();
        ArgumentCaptor<PullRequestEventDto> captor = ArgumentCaptor.forClass(PullRequestEventDto.class);
        verify(handler).onPullRequestUpdated(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo(action);
        assertThat(captor.getValue().getChangedLabel()).isEqualTo("no-story");
        assertThat(captor.getValue().getLabels()).isEqualTo("labeled".equals(action) ? java.util.List.of("no-story") : java.util.List.of());
    }

    @Test
    void mergedPullRequestGoesToLedger() {
        route("pull_request", "pull_request_closed_merged.json").getWork().run();
        ArgumentCaptor<PullRequestEventDto> captor = ArgumentCaptor.forClass(PullRequestEventDto.class);
        verify(handler).onPullRequestMerged(captor.capture());
        assertThat(captor.getValue().getMergeCommitSha()).isEqualTo("m3rg3d");
    }

    @Test
    void humanCommandIsRouted() {
        route("issue_comment", "issue_comment_command.json").getWork().run();
        ArgumentCaptor<PullRequestCommentEventDto> captor = ArgumentCaptor.forClass(PullRequestCommentEventDto.class);
        verify(handler).onCommand(captor.capture());
        assertThat(captor.getValue().getPullRequestNumber()).isEqualTo(7);
        assertThat(captor.getValue().getCommenter().getLogin()).isEqualTo("tech-lead");
        assertThat(captor.getValue().getBody()).startsWith("/gatemarshal accept");
    }

    @Test
    void commandOnAnIssueGoesToTheBaseline() {
        WebhookRoute route = route("issue_comment", "issue_comment_on_issue.json");
        assertThat(route.getDescription()).startsWith("command on issue sudharsan-g/payment-service#7");
        route.getWork().run();
        verify(handler).onIssueCommand(any());
        verify(handler, org.mockito.Mockito.never()).onCommand(any());
    }

    @Test
    void reposAddedToTheAppGetABaseline() {
        WebhookRoute route = route("installation_repositories", "installation_repositories_added.json");
        route.getWork().run();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.List<com.gatemarshal.github.dto.RepoRefDto>> repos = ArgumentCaptor.forClass(java.util.List.class);
        verify(handler).onRepositoriesInstalled(repos.capture());
        assertThat(repos.getValue()).extracting(com.gatemarshal.github.dto.RepoRefDto::getFullName)
                .containsExactly("sudharsan-g/inventory-service");
        assertThat(repos.getValue().get(0).getInstallationId()).isEqualTo(99887766L);
    }

    @Test
    void reposRemovedFromTheAppAreIgnored() {
        assertThat(route("installation_repositories", "installation_repositories_removed.json").getWork()).isNull();
    }

    @Test
    void checkRunButtonIsRouted() {
        route("check_run", "check_run_requested_action.json").getWork().run();
        ArgumentCaptor<CheckRunActionEventDto> captor = ArgumentCaptor.forClass(CheckRunActionEventDto.class);
        verify(handler).onCheckRunAction(captor.capture());
        CheckRunActionEventDto event = captor.getValue();
        assertThat(event.getActionIdentifier()).isEqualTo("accept");
        assertThat(event.getCheckRunId()).isEqualTo(4242L);
        assertThat(event.getPullRequestNumbers()).containsExactly(7);
        assertThat(event.getSender().getLogin()).isEqualTo("tech-lead");
    }

    @Test
    void rerunOfOurCheckTriggersRecheck() {
        route("check_run", "check_run_rerequested.json").getWork().run();
        verify(handler).onRecheckRequested(any());
    }

    @Test
    void rerunAllChecksTriggersRecheck() {
        WebhookRoute route = route("check_suite", "check_suite_rerequested.json");
        route.getWork().run();
        org.mockito.ArgumentCaptor<com.gatemarshal.github.dto.CheckRunActionEventDto> run =
                org.mockito.ArgumentCaptor.forClass(com.gatemarshal.github.dto.CheckRunActionEventDto.class);
        verify(handler).onRecheckRequested(run.capture());
        assertThat(run.getValue().getHeadSha()).isEqualTo("abc123");
        assertThat(run.getValue().getPullRequestNumbers()).containsExactly(7);
        assertThat(run.getValue().getSender().getLogin()).isEqualTo("tech-lead");
    }

    @ParameterizedTest
    @CsvSource({
        "check_suite,   check_suite_other_app.json",
        "check_suite,   check_suite_completed.json",
        "pull_request,  pull_request_closed_unmerged.json",
        "pull_request,  pull_request_labeled.json",
        "issue_comment, issue_comment_command_bot.json",
        "issue_comment, issue_comment_plain.json",
        "issue_comment, issue_comment_edited.json",
        "check_run,     check_run_other_app.json",
        "check_run,     check_run_completed.json",
        "ping,          ping.json",
        "installation,  ping.json",
        "push,          ping.json",
    })
    void irrelevantEventsAreIgnored(String event, String fixture) {
        WebhookRoute route = route(event, fixture);
        assertThat(route.isIgnored()).as(route.getDescription()).isTrue();
        verifyNoInteractions(handler);
    }

    @Test
    void checkRunActionsAreIgnoredWhenAppIdIsNotConfigured() {
        WebhookDispatcher noAppId = new WebhookDispatcher(new WebhookEventMapper(), handler, "");
        WebhookRoute route = noAppId.route("check_run", "d-1", Fixtures.payload("check_run_requested_action.json"));
        assertThat(route.isIgnored()).isTrue();
    }

    @Test
    void missingEventHeaderIsIgnored() {
        assertThat(dispatcher.route(null, "d-1", Fixtures.payload("ping.json")).isIgnored()).isTrue();
    }
}
