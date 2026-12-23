package com.gatemarshal.github;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives GitHub App webhooks. For now (T04) it only verifies the signature and logs the event,
 * which is enough to prove the App, relay and secret are wired up. Event handling lands in T12.
 */
@RestController
public class GitHubWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookController.class);

    private final WebhookSignatureVerifier verifier;

    public GitHubWebhookController(WebhookSignatureVerifier verifier) {
        this.verifier = verifier;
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
        log.info("GitHub webhook accepted: event={} delivery={} bytes={}", event, delivery, body.length);
        return ResponseEntity.accepted().body("ok");
    }
}
