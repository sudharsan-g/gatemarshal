package com.gatemarshal.github.dto;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class CheckRunDto {

    long id;
    String status;
    String conclusion;
    String htmlUrl;
}
