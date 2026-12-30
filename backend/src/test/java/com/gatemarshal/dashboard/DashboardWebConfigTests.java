package com.gatemarshal.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DashboardWebConfigTests {

    @Test
    void onlyRealFileExtensionsAreAssets() {
        assertThat(DashboardWebConfig.ASSET.matcher("assets/index-abc.js").matches()).isTrue();
        assertThat(DashboardWebConfig.ASSET.matcher("favicon.svg").matches()).isTrue();
        assertThat(DashboardWebConfig.ASSET.matcher("rules/payment.max_attempts").matches()).isFalse();
        assertThat(DashboardWebConfig.ASSET.matcher("stories/PAY-7").matches()).isFalse();
    }
}
