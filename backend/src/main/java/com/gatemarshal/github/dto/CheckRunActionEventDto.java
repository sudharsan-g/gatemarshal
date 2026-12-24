package com.gatemarshal.github.dto;

import java.util.List;

import lombok.Builder;
import lombok.Value;

/**
 * A user acted on a GateMarshal check run: clicked one of its buttons ({@code requested_action},
 * e.g. "accept") or clicked "Re-run" ({@code rerequested}, where {@code actionIdentifier} is null).
 */
@Value
@Builder
public class CheckRunActionEventDto {

    String deliveryId;
    String action;
    RepoRefDto repo;
    long checkRunId;
    String headSha;
    String actionIdentifier;
    @Builder.Default
    List<Integer> pullRequestNumbers = List.of();
    ActorDto sender;
}
