package com.gatemarshal.dashboard;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** What the dashboard API returns (T31). Read from the ledger; nothing here is stored elsewhere. */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    /** Header data: where the ledger is and how much is in it. */
    @Value
    @Builder
    public static class OverviewDto {
        String ledgerRepo;
        String branch;
        int baselineSprint;
        String baselineNote;
        @Singular
        List<Integer> sprints;
        @Singular
        List<ServiceDto> services;
        int stories;
        int rules;
        int rulesAwaiting;
        int drifts;
        int driftsOpen;
    }

    @Value
    @Builder
    public static class ServiceDto {
        String name;
        String squad;
        String techLead;
        String summary;
        int rules;
        int stories;
    }

    /** Services, stories, rules and drifts with the links between them. */
    @Value
    @Builder
    public static class GraphDto {
        @Singular
        List<GraphNodeDto> nodes;
        @Singular
        List<GraphEdgeDto> edges;
    }

    @Value
    @Builder
    public static class GraphNodeDto {
        /** "service:payment-service", "story:PAY-12", "rule:payment.max_attempts", "drift:PAY-12:1". */
        String id;
        /** service, story, rule or drift. */
        String kind;
        String label;
        /** The key to open: service name, story key or rule key; for a drift, its story key. */
        String ref;
        String service;
        Integer sprint;
        /** A rule's status (current, awaiting_confirmation, dropped, removed); a drift's (fixed, accepted, open); a story's verdict. */
        String status;
    }

    @Value
    @Builder
    public static class GraphEdgeDto {
        String source;
        String target;
        /** in (story in service), binds (rule binds service), touches (story touched rule), found (drift found on story), on (drift on rule). */
        String kind;
    }

    /** One drift GateMarshal found, and what happened to it. */
    @Value
    @Builder(toBuilder = true)
    public static class DriftDto {
        String storyKey;
        String storySummary;
        String service;
        Integer sprint;
        String title;
        /** extra, missing, changed or conflict; null when the ledger didn't record it. */
        String type;
        /** fixed (before the merge), accepted (by a reviewer) or open (merged unresolved). */
        String status;
        String ruleKey;
        String by;
        String reason;
        String pullRequestUrl;
    }

    @Value
    @Builder
    public static class StorySummaryDto {
        String key;
        String summary;
        String service;
        Integer sprint;
        String epic;
        String status;
        String resolution;
        boolean checked;
        /** no_drift, drift, needs_clarification or null before GateMarshal. */
        String verdict;
        int drifts;
        String pullRequestUrl;
        Integer pullRequestNumber;
    }

    @Value
    @Builder
    public static class StoryDetailDto {
        StorySummaryDto story;
        /** The story as the tracker had it, from the story node. */
        String storyText;
        String releaseNote;
        String mergedCommit;
        String mergedOn;
        String checkedCommit;
        @Singular
        List<DriftDto> drifts;
        @Singular
        List<RuleSummaryDto> rules;
    }

    @Value
    @Builder
    public static class RuleSummaryDto {
        String key;
        String statement;
        String status;
        String storyKey;
        @Singular
        List<String> services;
        boolean acceptedDrift;
    }

    @Value
    @Builder
    public static class RuleDetailDto {
        RuleSummaryDto rule;
        /** baseline (read from the code on day one) or merged_pr. */
        String source;
        String codeFile;
        Integer codeStartLine;
        Integer codeEndLine;
        String codeUrl;
        /** The code the rule lives in, from the rule node. */
        String snippet;
        @Singular("timelineEntry")
        List<TimelineEntryDto> timeline;
        /** A drift on this rule a reviewer accepted, as one sentence; null if none. */
        String acceptedDrift;
        String confirmedBy;
        String confirmedOn;
        /** What GateMarshal extracted, when the tech lead reworded the rule on confirming. */
        String extractedStatement;
        String droppedBy;
        String droppedReason;
    }

    @Value
    @Builder
    public static class TimelineEntryDto {
        String storyKey;
        String storySummary;
        Integer sprint;
        String statement;
        String status;
    }

    /** One service in one sprint. */
    @Value
    @Builder
    public static class TrendDto {
        int sprint;
        String service;
        int checked;
        int drifts;
        int fixed;
        int accepted;
        int open;
        int clarifications;
    }

    @Value
    @Builder
    public static class ReleaseNotesDto {
        int sprint;
        @Singular
        List<ReleaseNoteDto> notes;
    }

    @Value
    @Builder
    public static class ReleaseNoteDto {
        String storyKey;
        String summary;
        String service;
        /** The release note GateMarshal wrote at the check; null for stories without one. */
        String note;
        String resolution;
        int openDrifts;
        int acceptedDrifts;
        String pullRequestUrl;
    }
}
