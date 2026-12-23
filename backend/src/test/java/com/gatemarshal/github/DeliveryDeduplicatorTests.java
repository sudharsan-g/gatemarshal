package com.gatemarshal.github;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeliveryDeduplicatorTests {

    @Test
    void secondSightingIsDuplicate() {
        DeliveryDeduplicator d = new DeliveryDeduplicator();
        assertThat(d.firstTime("a")).isTrue();
        assertThat(d.firstTime("a")).isFalse();
        assertThat(d.firstTime("b")).isTrue();
    }

    @Test
    void forgottenIdCanBeProcessedAgain() {
        DeliveryDeduplicator d = new DeliveryDeduplicator();
        d.firstTime("a");
        d.forget("a");
        assertThat(d.firstTime("a")).isTrue();
    }

    @Test
    void nullIdIsNeverADuplicate() {
        DeliveryDeduplicator d = new DeliveryDeduplicator();
        assertThat(d.firstTime(null)).isTrue();
        assertThat(d.firstTime(null)).isTrue();
    }

    @Test
    void oldestIdsAreEvictedPastCapacity() {
        DeliveryDeduplicator d = new DeliveryDeduplicator();
        for (int i = 0; i <= DeliveryDeduplicator.CAPACITY; i++) {
            d.firstTime("id-" + i);
        }
        assertThat(d.firstTime("id-0")).isTrue();
        assertThat(d.firstTime("id-" + DeliveryDeduplicator.CAPACITY)).isFalse();
    }
}
