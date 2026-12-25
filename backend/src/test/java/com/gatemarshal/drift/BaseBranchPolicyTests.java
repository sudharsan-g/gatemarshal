package com.gatemarshal.drift;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BaseBranchPolicyTests {

    @Test
    void ignoresOnlyTheListedBranches() {
        BaseBranchPolicy policy = new BaseBranchPolicy(" demo/without-gatemarshal , sandbox ");

        assertThat(policy.getIgnoredBranches()).containsExactlyInAnyOrder("demo/without-gatemarshal", "sandbox");
        assertThat(policy.isIgnored("demo/without-gatemarshal")).isTrue();
        assertThat(policy.isIgnored("main")).isFalse();
        assertThat(policy.isIgnored(null)).isFalse();
    }

    @Test
    void emptySettingIgnoresNothing() {
        BaseBranchPolicy policy = new BaseBranchPolicy("");

        assertThat(policy.getIgnoredBranches()).isEmpty();
        assertThat(policy.isIgnored("main")).isFalse();
    }
}
