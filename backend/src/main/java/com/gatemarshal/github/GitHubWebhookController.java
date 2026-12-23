package com.gatemarshal.github;

import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.gatemarshal.github.WebhookDispatcher.Route;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives GitHub App webhooks: checks the signature, drops repeated deliveries, routes the event
 * and runs the resulting work in the background. Always answers fast; slow work never blocks GitHub.
 */
@RestController
public class GitHubWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookController.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final WebhookSignatureVerifier verifier;
    private final DeliveryDeduplicator deduplicator;
    private final WebhookDispatcher dispatcher;
    private final ThreadPoolTaskExecutor executor;

    public GitHubWebhookController(WebhookSignatureVerifier verifier, DeliveryDeduplicator deduplicator,
            WebhookDispatcher dispatcher, ThreadPoolTaskExecutor webhookExecutor) {
        this.verifier = verifier;
        this.deduplicator = deduplicator;
        this.dispatcher = dispatcher;
        this.executor = webhookExecutor;
    }

    @PostMapping("/api/github/webhook")
    public ResponseEntity<String> receive(
            @RequestBody byte[] body,
            @RequestHeader(value = "X-GitHub-Event", required = false) String event,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String delivery,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature) {

        if (!verifier.isConfigured()) {
            log.error("Webhook received but GITHUB_WEBHOOK_SECRET is not set; rejecting delivery {}", delivery);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("webhook secret not configured");
        }
        if (!verifier.isValid(body, signature)) {
            log.warn("Rejected webhook delivery {} ({}): bad or missing signature", delivery, event);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("invalid signature");
        }

        JsonNode payload;
        try {
            payload = JSON.readTree(body);
        } catch (JacksonException e) {
            log.warn("Webhook delivery {} ({}) is not valid JSON", delivery, event);
            return ResponseEntity.badRequest().body("invalid JSON");
        }

        if (!deduplicator.firstTime(delivery)) {
            log.info("Duplicate webhook delivery {} ({}) skipped", delivery, event);
            return ResponseEntity.ok("duplicate delivery ignored");
        }

        Route route = dispatcher.route(event, delivery, payload);
        if (route.ignored()) {
            log.info("GitHub webhook accepted: event={} delivery={} ignored: {}", event, delivery, route.description());
            return ResponseEntity.accepted().body("ignored: " + route.description());
        }

        try {
            executor.execute(() -> run(route, event, delivery));
        } catch (RejectedExecutionException e) {
            deduplicator.forget(delivery);
            log.error("Webhook queue full; delivery {} ({}) not processed, GitHub can redeliver it", delivery, event);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("busy, redeliver later");
        }
        log.info("GitHub webhook accepted: event={} delivery={} queued: {}", event, delivery, route.description());
        return ResponseEntity.accepted().body("queued: " + route.description());
    }

    private void run(Route route, String event, String delivery) {
        try {
            route.work().run();
        } catch (RuntimeException e) {
            // Let a manual "Redeliver" from GitHub's Recent Deliveries try again.
            deduplicator.forget(delivery);
            log.error("Processing webhook delivery {} ({}: {}) failed", delivery, event, route.description(), e);
        }
    }
}
