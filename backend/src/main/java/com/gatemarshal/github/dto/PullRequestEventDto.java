package com.gatemarshal.github.dto;

import lombok.Builder;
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
    ActorDto sender;
}
