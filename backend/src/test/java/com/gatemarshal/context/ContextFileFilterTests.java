package com.gatemarshal.context;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ContextFileFilterTests {

    @ParameterizedTest
    @ValueSource(strings = {"src/main/java/com/shopflow/payment/PaymentService.java", "src/main/resources/application.yml",
            "src/main/resources/db/migration/V2__stock.sql", "pom.xml", "web/src/cart.ts"})
    void businessFilesAreKept(String path) {
        assertThat(ContextFileFilter.skipReason(path)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "package-lock.json, lockfile",
            "web/yarn.lock, lockfile",
            "src/test/java/com/shopflow/payment/PaymentServiceTest.java, test",
            "src/main/java/com/shopflow/CartServiceTests.java, test",
            "web/src/cart.spec.ts, test",
            ".github/workflows/ci.yml, CI",
            "target/classes/App.class, generated or tooling",
            "README.md, not code",
            "docs/setup.md, docs",
            "assets/logo.png, not code",
            "mvnw, not code"})
    void otherFilesAreSkippedWithAReason(String path, String reason) {
        assertThat(ContextFileFilter.skipReason(path)).isEqualTo(reason);
    }
}
