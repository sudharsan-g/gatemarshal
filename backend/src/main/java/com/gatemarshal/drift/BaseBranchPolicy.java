package com.gatemarshal.drift;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Base branches GateMarshal leaves alone. The demo uses one per service repo,
 * {@code demo/without-gatemarshal}, to show what the same PR does when nothing checks it.
 */
@Component
public class BaseBranchPolicy {

    private final Set<String> ignoredBranches;

    public BaseBranchPolicy(@Value("${gatemarshal.ignore-base-branches:}") String ignoredBranches) {
        this.ignoredBranches = Arrays.stream(ignoredBranches.split(","))
                .map(String::trim)
                .filter(b -> !b.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public Set<String> getIgnoredBranches() {
        return ignoredBranches;
    }

    public boolean isIgnored(String baseRef) {
        return baseRef != null && ignoredBranches.contains(baseRef);
    }
}
