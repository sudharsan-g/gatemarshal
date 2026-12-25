package com.gatemarshal.tracker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Reads the demo stories from a real Jira. Runs only when GATEMARSHAL_JIRA_LIVE=1, with
 * JIRA_BASE_URL, JIRA_EMAIL and JIRA_API_TOKEN set and the demo storyline seeded (scripts/seed_jira.py).
 */
@EnabledIfEnvironmentVariable(named = "GATEMARSHAL_JIRA_LIVE", matches = "1")
class JiraClientLiveTests {

    private final JiraClient jira = new JiraClient(System.getenv("JIRA_BASE_URL"), System.getenv("JIRA_EMAIL"),
            System.getenv("JIRA_API_TOKEN"), "customfield_10020");

    @Test
    void readsTheLiveSiblingClash() {
        StoryDto refund = jira.findStory("REF-10").orElseThrow();
        print(refund);

        assertThat(refund.getSummary()).isEqualTo("Refunds go to store credit on the customer's account");
        assertThat(refund.getEpicKey()).isEqualTo("CHK-12");
        assertThat(refund.getSprintName()).isEqualTo("Sprint 8");
        assertThat(refund.getPlan()).startsWith("Plan:");
        assertThat(refund.getSiblings()).extracting(StorySummaryDto::getKey).contains("CHK-13");
    }

    @Test
    void readsAStoryUnderAnEpicInItsOwnProject() {
        StoryDto story = jira.findStory("CHK-14").orElseThrow();
        print(story);

        assertThat(story.getEpicKey()).isEqualTo("CHK-8");
        assertThat(story.getEpicSummary()).isEqualTo("Cart and order flow");
        assertThat(story.getSiblings()).extracting(StorySummaryDto::getKey).contains("CHK-9", "CHK-11", "CHK-15");
        assertThat(story.getDescription()).contains("200 ms");
    }

    @Test
    void unknownKeyIsNotFound() {
        assertThat(jira.findStory("PAY-999")).isEmpty();
    }

    private static void print(StoryDto s) {
        System.out.printf("%s '%s' [%s/%s] %s (%s), epic %s '%s', siblings %s%n  description: %s%n  plan: %s%n",
                s.getKey(), s.getSummary(), s.getStatus(), s.getStatusCategory(), s.getSprintName(), s.getSprintState(),
                s.getEpicKey(), s.getEpicSummary(),
                s.getSiblings().stream().map(x -> x.getKey() + " (" + x.getService() + ", " + x.getStatus() + ")").toList(),
                s.getDescription().replace("\n", " / "), s.getPlan());
    }
}
