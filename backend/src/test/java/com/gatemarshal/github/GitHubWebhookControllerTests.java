package com.gatemarshal.github;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.gatemarshal.github.handler.GateMarshalEventHandler;

@SpringBootTest(properties = {
    "gatemarshal.github.webhook-secret=test-secret",
    "gatemarshal.github.app-id=6026569"
})
@AutoConfigureMockMvc
class GitHubWebhookControllerTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    WebhookSignatureVerifier verifier;

    @MockitoBean
    GateMarshalEventHandler handler;

    @AfterEach
    void resetHandler() {
        reset(handler);
    }

    private String sign(byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(verifier.hmac(body));
    }

    private ResultActions send(String event, String delivery, byte[] body) throws Exception {
        return mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", event)
                .header("X-GitHub-Delivery", delivery)
                .header("X-Hub-Signature-256", sign(body))
                .content(body));
    }

    @Test
    void pingIsAcceptedAndIgnored() throws Exception {
        send("ping", UUID.randomUUID().toString(), Fixtures.bytes("ping.json"))
           .andExpect(status().isAccepted());
    }

    @Test
    void openedPullRequestIsQueuedAndHandled() throws Exception {
        send("pull_request", UUID.randomUUID().toString(), Fixtures.bytes("pull_request_opened.json"))
           .andExpect(status().isAccepted())
           .andExpect(content().string("queued: check sudharsan-g/payment-service#7 (opened)"));
        verify(handler, timeout(2000)).onPullRequestUpdated(any());
    }

    @Test
    void repeatedDeliveryIsHandledOnce() throws Exception {
        String delivery = UUID.randomUUID().toString();
        byte[] body = Fixtures.bytes("pull_request_opened.json");
        send("pull_request", delivery, body).andExpect(status().isAccepted());
        send("pull_request", delivery, body)
           .andExpect(status().isOk())
           .andExpect(content().string("duplicate delivery ignored"));
        verify(handler, timeout(2000).times(1)).onPullRequestUpdated(any());
    }

    @Test
    void failedProcessingCanBeRedelivered() throws Exception {
        doThrow(new IllegalStateException("boom")).when(handler).onPullRequestMerged(any());
        String delivery = UUID.randomUUID().toString();
        byte[] body = Fixtures.bytes("pull_request_closed_merged.json");
        send("pull_request", delivery, body).andExpect(status().isAccepted());
        verify(handler, timeout(2000)).onPullRequestMerged(any());
        Thread.sleep(200); // let the failure handler forget the delivery ID

        send("pull_request", delivery, body).andExpect(status().isAccepted());
        verify(handler, timeout(2000).times(2)).onPullRequestMerged(any());
    }

    @Test
    void invalidJsonIsRejected() throws Exception {
        byte[] body = "{not json".getBytes(StandardCharsets.UTF_8);
        send("pull_request", UUID.randomUUID().toString(), body).andExpect(status().isBadRequest());
    }

    @Test
    void rejectsWrongSignature() throws Exception {
        byte[] body = Fixtures.bytes("ping.json");
        mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "ping")
                .header("X-Hub-Signature-256", sign("tampered".getBytes(StandardCharsets.UTF_8)))
                .content(body))
           .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsMissingSignature() throws Exception {
        mvc.perform(post("/api/github/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "ping")
                .content(Fixtures.bytes("ping.json")))
           .andExpect(status().isUnauthorized());
        verify(handler, times(0)).onPullRequestUpdated(any());
    }
}
