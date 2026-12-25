package com.gatemarshal.tracker;

import java.util.concurrent.CompletableFuture;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/** On startup, checks in the background that the Jira settings work, and logs the result. */
@Slf4j
@Component
public class TrackerStartupCheck {

    private final JiraClient jira;

    public TrackerStartupCheck(JiraClient jira) {
        this.jira = jira;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void checkTracker() {
        if (!jira.isConfigured()) {
            log.warn("Jira not configured (JIRA_BASE_URL / JIRA_EMAIL / JIRA_API_TOKEN): story keys are not checked against Jira");
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                log.info("{}: signed in as {}", jira.getDescription(), jira.getAccountName());
            } catch (RuntimeException e) {
                log.error("Jira sign-in failed: {}", e.getMessage());
            }
        });
    }
}
