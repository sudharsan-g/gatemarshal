package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** A new comment on a pull request ({@code issue_comment} on an issue that is a PR). */
@Value
@Builder(toBuilder = true)
public class PullRequestCommentEventDto {

    String deliveryId;
    RepoRefDto repo;
    int pullRequestNumber;
    long commentId;
    String body;
    ActorDto commenter;
}
