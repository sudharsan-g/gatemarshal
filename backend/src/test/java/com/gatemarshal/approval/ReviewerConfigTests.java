package com.gatemarshal.approval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReviewerConfigTests {

    @Test
    void readsLoginsWithOrWithoutAt() {
        ReviewerConfig c = ReviewerConfig.parse("reviewers:\n  - '@Tech-Lead'\n  - second-tl\n");
        assertThat(c.getReviewers()).containsExactly("Tech-Lead", "second-tl");
        assertThat(c.isReviewer("tech-lead")).isTrue();
        assertThat(c.isReviewer("someone-else")).isFalse();
        assertThat(c.mentions()).isEqualTo("@Tech-Lead, @second-tl");
        assertThat(c.getProblem()).isNull();
    }

    @Test
    void anEmptyFileOrNoReviewersMeansNobody() {
        assertThat(ReviewerConfig.parse("").getReviewers()).isEmpty();
        assertThat(ReviewerConfig.parse("other: 1\n").getReviewers()).isEmpty();
        assertThat(ReviewerConfig.parse("reviewers: []\n").getReviewers()).isEmpty();
    }

    @Test
    void aBrokenFileIsReported() {
        assertThat(ReviewerConfig.parse("reviewers: [unclosed").getProblem()).contains("not valid YAML");
        assertThat(ReviewerConfig.parse("reviewers: tech-lead\n").getProblem()).contains("should be a list");
        assertThat(ReviewerConfig.parse("- just a list\n").getProblem()).contains("should be a map");
    }
}
