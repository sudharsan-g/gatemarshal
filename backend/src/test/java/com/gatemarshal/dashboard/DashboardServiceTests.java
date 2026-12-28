package com.gatemarshal.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.gatemarshal.github.api.GitHubAppJwtFactory;
import com.gatemarshal.github.api.GitHubClient;

class DashboardServiceTests {

    private final GitHubClient github = mock(GitHubClient.class);
    private final GitHubAppJwtFactory app = mock(GitHubAppJwtFactory.class);
    private final Clock clock = Clock.fixed(Instant.parse("2027-01-08T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void withoutALedgerTheDashboardSaysWhatToSet() {
        when(app.isConfigured()).thenReturn(true);
        assertThatThrownBy(() -> new DashboardService(github, app, "", "main", clock).view())
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("set LEDGER_REPO");
    }

    @Test
    void theLedgerIsReadAtOneCommitAndKeptBriefly() {
        when(app.isConfigured()).thenReturn(true);
        when(github.getRepoInstallationId("sudharsan-g", "gatemarshal-ledger")).thenReturn(7L);
        when(github.resolveCommit(any(), anyString())).thenReturn("abc1234def");
        when(github.getFileContent(any(), anyString(), anyString())).thenAnswer(i -> i.getArgument(1).equals("ledger.json")
                ? Optional.of("{\"version\":1,\"baseline\":{\"sprint\":6},\"services\":[],\"stories\":[],\"rules\":[]}")
                : Optional.empty());
        DashboardService service = new DashboardService(github, app, "sudharsan-g/gatemarshal-ledger", "main", clock);

        LedgerView first = service.view();
        assertThat(service.view()).isSameAs(first);
        assertThat(first.rule("x.y")).isEmpty();
        verify(github, times(1)).resolveCommit(any(), anyString());
        verify(github).getFileContent(any(), org.mockito.ArgumentMatchers.eq("ledger.json"), org.mockito.ArgumentMatchers.eq("abc1234def"));
    }
}
