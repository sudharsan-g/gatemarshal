package com.gatemarshal.github.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Signs the short-lived JWT that authenticates GateMarshal as its GitHub App. The JWT is only
 * used to get installation tokens and to read the App itself; everything else uses those tokens.
 */
@Slf4j
@Component
public class GitHubAppJwtFactory {

    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final String appId;
    private final String privateKeyPath;
    private final Clock clock;
    private volatile PrivateKey privateKey;

    @Autowired
    public GitHubAppJwtFactory(@Value("${gatemarshal.github.app-id:}") String appId,
            @Value("${gatemarshal.github.private-key-path:}") String privateKeyPath, Clock clock) {
        this.appId = appId == null ? "" : appId.trim();
        this.privateKeyPath = privateKeyPath == null ? "" : privateKeyPath.trim();
        this.clock = clock;
    }

    /** Package-private: lets tests use an in-memory key. */
    GitHubAppJwtFactory(String appId, PrivateKey privateKey, Clock clock) {
        this.appId = appId;
        this.privateKeyPath = "";
        this.clock = clock;
        this.privateKey = privateKey;
    }

    public String getAppId() {
        return appId;
    }

    public boolean isConfigured() {
        return !appId.isEmpty() && (privateKey != null || !privateKeyPath.isEmpty());
    }

    /** A JWT valid for 9 minutes, back-dated 60 seconds for clock drift, as GitHub recommends. */
    public String createJwt() {
        if (!isConfigured()) {
            throw new IllegalStateException("GITHUB_APP_ID and GITHUB_PRIVATE_KEY_PATH must be set");
        }
        Instant now = clock.instant();
        String header = encode("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = encode("{\"iat\":" + now.minusSeconds(60).getEpochSecond()
                + ",\"exp\":" + now.plusSeconds(9 * 60).getEpochSecond()
                + ",\"iss\":\"" + appId + "\"}");
        String signingInput = header + "." + payload;
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(key());
            rsa.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + BASE64_URL.encodeToString(rsa.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign the GitHub App JWT", e);
        }
    }

    private PrivateKey key() {
        PrivateKey key = privateKey;
        if (key == null) {
            synchronized (this) {
                if (privateKey == null) {
                    privateKey = PemKeys.readRsaPrivateKey(readPem(resolveKeyPath()));
                }
                key = privateKey;
            }
        }
        return key;
    }

    /**
     * The .env path is written relative to the repo root, but the backend usually runs from
     * backend/, so a relative path that is not found is also tried one level up.
     */
    private Path resolveKeyPath() {
        Path path = Path.of(privateKeyPath);
        if (!Files.exists(path) && !path.isAbsolute() && Files.exists(Path.of("..").resolve(path))) {
            path = Path.of("..").resolve(path);
        }
        if (!Files.exists(path)) {
            throw new IllegalStateException("GitHub App private key not found at " + path.toAbsolutePath().normalize());
        }
        log.info("Using GitHub App private key {}", path.toAbsolutePath().normalize());
        return path;
    }

    private static String readPem(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read GitHub App private key " + path, e);
        }
    }

    private static String encode(String json) {
        return BASE64_URL.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
