package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** A comment on a pull request's Conversation tab. */
@Value
@Builder
public class IssueCommentDto {

    long id;
    String body;
    String htmlUrl;
}
