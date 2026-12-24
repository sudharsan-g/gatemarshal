package com.gatemarshal.github.api;

import java.util.concurrent.CompletableFuture;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.GitHubAppDto;

import lombok.extern.slf4j.Slf4j;

/** On startup, checks in the background that the App ID and private key work, and logs the result. */
@Slf4j
@Component
public class GitHubAppStartupCheck {

    private final GitHubAppJwtFactory jwt;
    private final GitHubClient github;

    public GitHubAppStartupCheck(GitHubAppJwtFactory jwt, GitHubClient github) {
        this.jwt = jwt;
        this.github = github;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void checkAppCredentials() {
        if (!jwt.isConfigured()) {
            log.warn("GitHub App not configured (GITHUB_APP_ID / GITHUB_PRIVATE_KEY_PATH): GateMarshal cannot call GitHub");
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                GitHubAppDto app = github.getAuthenticatedApp();
                log.info("GitHub App authenticated: {} (id {}), bot account {}[bot]", app.getName(), app.getId(), app.getSlug());
            } catch (RuntimeException e) {
                log.error("GitHub App authentication failed: {}", e.getMessage());
            }
        });
    }
}
