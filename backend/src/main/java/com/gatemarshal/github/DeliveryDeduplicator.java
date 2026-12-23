package com.gatemarshal.github;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Remembers recent X-GitHub-Delivery IDs so a delivery GitHub sends twice is processed once.
 * In memory and bounded: enough for a single instance; a restart forgets old IDs.
 */
@Component
public class DeliveryDeduplicator {

    static final int CAPACITY = 5_000;

    private final Map<String, Boolean> seen = new LinkedHashMap<>(256, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > CAPACITY;
        }
    };

    /** Records the ID. Returns false if it was already recorded. Null IDs are never treated as duplicates. */
    public synchronized boolean firstTime(String deliveryId) {
        if (deliveryId == null) {
            return true;
        }
        return seen.putIfAbsent(deliveryId, Boolean.TRUE) == null;
    }

    /** Forgets an ID so a redelivery is processed again, e.g. after processing failed. */
    public synchronized void forget(String deliveryId) {
        if (deliveryId != null) {
            seen.remove(deliveryId);
        }
    }
}
