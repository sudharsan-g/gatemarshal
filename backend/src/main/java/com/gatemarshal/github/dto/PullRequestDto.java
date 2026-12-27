package com.gatemarshal.github.dto;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** A pull request as the GitHub API returns it now (title and body may have changed since the webhook). */
@Value
@Builder
public class PullRequestDto {

    int number;
    String state;
    /** True once the PR is merged (T30: rules are confirmed after the merge). */
    boolean merged;
    String title;
    String body;
    boolean draft;
    String headRef;
    String headSha;
    String baseRef;
    String authorLogin;
    String authorType;
    @Singular
    List<String> labels;
    String htmlUrl;
}
