package com.gatemarshal.github.dto;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** The parts of a {@code pull_request} webhook GateMarshal uses. */
@Value
@Builder
public class PullRequestEventDto {

    String deliveryId;
    String action;
    RepoRefDto repo;
    int number;
    String title;
    String body;
    String headRef;
    String headSha;
    String baseRef;
    boolean draft;
    boolean merged;
    String mergeCommitSha;
    ActorDto author;
    @Singular
    List<String> labels;
    /** The label added or removed, for {@code labeled}/{@code unlabeled} events. */
    String changedLabel;
    /** What an {@code edited} event changed: "title", "body" and/or "base" (T42). */
    @Singular
    List<String> editedFields;
    ActorDto sender;
}
