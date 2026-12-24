package com.gatemarshal.github.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GitHubAppJwtFactoryTests {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void jwtIsSignedWithTheAppKeyAndHasGitHubClaims() throws Exception {
        String token = new GitHubAppJwtFactory("6026569", TestKeys.PAIR.getPrivate(), CLOCK).createJwt();
        String[] parts = token.split("\\.");
        assertThat(parts).hasSize(3);

        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initVerify(TestKeys.PAIR.getPublic());
        rsa.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(rsa.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();

        JsonNode header = JsonMapper.builder().build().readTree(Base64.getUrlDecoder().decode(parts[0]));
        JsonNode claims = JsonMapper.builder().build().readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(header.path("alg").asString()).isEqualTo("RS256");
        assertThat(claims.path("iss").asString()).isEqualTo("6026569");
        assertThat(claims.path("iat").asLong()).isEqualTo(NOW.getEpochSecond() - 60);
        assertThat(claims.path("exp").asLong()).isEqualTo(NOW.getEpochSecond() + 540);
    }

    @Test
    void readsGitHubPemFile(@TempDir Path dir) throws Exception {
        Path pem = Files.writeString(dir.resolve("app.pem"), TestKeys.pem("RSA PRIVATE KEY", TestKeys.pkcs1()));
        GitHubAppJwtFactory factory = new GitHubAppJwtFactory("1", pem.toString(), CLOCK);
        assertThat(factory.isConfigured()).isTrue();
        assertThat(factory.createJwt().split("\\.")).hasSize(3);
    }

    @Test
    void notConfiguredWithoutAppIdOrKey() {
        GitHubAppJwtFactory none = new GitHubAppJwtFactory("", "", CLOCK);
        assertThat(none.isConfigured()).isFalse();
        assertThatThrownBy(none::createJwt).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingKeyFileGivesAClearError() {
        GitHubAppJwtFactory factory = new GitHubAppJwtFactory("1", "./no-such-key.pem", CLOCK);
        assertThatThrownBy(factory::createJwt).isInstanceOf(IllegalStateException.class).hasMessageContaining("not found");
    }
}
