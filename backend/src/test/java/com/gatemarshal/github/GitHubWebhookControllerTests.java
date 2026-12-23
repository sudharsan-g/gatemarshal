package com.gatemarshal.github;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "gatemarshal.github.webhook-secret=test-secret")
@AutoConfigureMockMvc
class GitHubWebhookControllerTests {

    private static final String BODY = "{\"zen\":\"Keep it logically awesome.\",\"hook_id\":1}";

    @Autowired
    MockMvc mvc;

    @Autowired
    WebhookSignatureVerifier verifier;

    private String sign(String body) {
        return "sha256=" + HexFormat.of().formatHex(verifier.hmac(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void acceptsCorrectlySignedPing() throws Exception {
        mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "ping")
                .header("X-GitHub-Delivery", "d-1")
                .header("X-Hub-Signature-256", sign(BODY))
                .content(BODY))
           .andExpect(status().isAccepted());
    }

    @Test
    void rejectsWrongSignature() throws Exception {
        mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "ping")
                .header("X-Hub-Signature-256", sign(BODY + "tampered"))
                .content(BODY))
           .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsMissingSignature() throws Exception {
        mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "ping")
                .content(BODY))
           .andExpect(status().isUnauthorized());
    }
}
