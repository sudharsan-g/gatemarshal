package com.gatemarshal.github.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PemKeysTests {

    @Test
    void readsGitHubStylePkcs1Key() {
        String pem = TestKeys.pem("RSA PRIVATE KEY", TestKeys.pkcs1());
        assertThat(PemKeys.readRsaPrivateKey(pem).getEncoded()).isEqualTo(TestKeys.pkcs8());
    }

    @Test
    void readsPkcs8Key() {
        String pem = TestKeys.pem("PRIVATE KEY", TestKeys.pkcs8());
        assertThat(PemKeys.readRsaPrivateKey(pem).getEncoded()).isEqualTo(TestKeys.pkcs8());
    }

    @Test
    void pkcs1WrapsToTheSameBytesTheJdkProduces() {
        assertThat(PemKeys.pkcs1ToPkcs8(TestKeys.pkcs1())).isEqualTo(TestKeys.pkcs8());
    }

    @Test
    void rejectsSomethingThatIsNotAKey() {
        assertThatThrownBy(() -> PemKeys.readRsaPrivateKey("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
