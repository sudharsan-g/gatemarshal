package com.gatemarshal.drift;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gatemarshal.github.dto.RepoRefDto;

import lombok.extern.slf4j.Slf4j;

/**
 * Writes and reads the signed state block in GateMarshal's PR comment, keyed with the webhook
 * secret: only this GateMarshal can write a block it will believe.
 */
@Slf4j
@Component
public class DriftStateCodec {

    private final byte[] key;

    public DriftStateCodec(@Value("${gatemarshal.github.webhook-secret:}") String webhookSecret) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            log.warn("No webhook secret: drift accept state is signed with a fixed key, so it is not protected");
            this.key = "gatemarshal-unsigned".getBytes(StandardCharsets.UTF_8);
        } else {
            this.key = ("gatemarshal-state:" + webhookSecret).getBytes(StandardCharsets.UTF_8);
        }
    }

    /** The full comment body: the report, then the hidden state. */
    public String commentBody(DriftCheckState state, RepoRefDto repo, int pullRequestNumber) {
        return DriftReport.comment(state, repo, pullRequestNumber) + "\n" + state.encode(key) + "\n";
    }

    public Optional<DriftCheckState> read(String commentBody) {
        return DriftCheckState.find(commentBody, key);
    }
}
