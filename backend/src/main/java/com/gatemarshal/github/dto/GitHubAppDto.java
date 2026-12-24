package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

/** The GitHub App GateMarshal is signed in as. Its bot account is {@code slug + "[bot]"}. */
@Value
@Builder
public class GitHubAppDto {

    long id;
    String slug;
    String name;
}
