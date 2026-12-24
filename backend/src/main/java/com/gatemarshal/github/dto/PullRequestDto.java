package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** A pull request as the GitHub API returns it now (title and body may have changed since the webhook). */
@Value
@Builder
public class PullRequestDto {

    int number;
    String state;
    String title;
    String body;
    boolean draft;
    String headRef;
    String headSha;
    String baseRef;
    String authorLogin;
    String htmlUrl;
}
