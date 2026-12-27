package com.gatemarshal.ledger;

import java.time.LocalDate;

import com.gatemarshal.drift.DriftCheckState;

import lombok.Builder;
import lombok.Value;

/** What GateMarshal knows about a merged PR when it records it in the ledger (T26). */
@Value
@Builder(toBuilder = true)
public class MergeFactsDto {
    /** GitHub owner of the service repo, for code links. */
    String owner;
    /** The service, which is its repo's name, e.g. "payment-service". */
    String service;
    int pullRequestNumber;
    String pullRequestUrl;
    String mergeCommitSha;
    LocalDate mergedOn;
    /** The last drift check, for the PR's merged head commit. */
    DriftCheckState state;
    /** From the tracker; null fields when it isn't set up or doesn't answer. */
    String storySummary;
    String storyDescription;
    String epicKey;
    /** Sprint number, or null when the story is in no numbered sprint. */
    Integer sprint;
}
