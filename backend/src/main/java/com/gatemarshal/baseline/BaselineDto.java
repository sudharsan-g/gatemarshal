package com.gatemarshal.baseline;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** What the day-one baseline read from one service (T39). */
@Value
@Builder
public class BaselineDto {
    String service;
    String repoUrl;
    /** The commit read, a full SHA. */
    String commit;
    String summary;
    @Singular
    List<BaselineRuleDto> rules;
    int filesRead;
    /** Files left out because the input was full. */
    @Singular("notRead")
    List<String> notRead;
    /** Rules Claude gave that did not hold up against the code, with why. */
    @Singular("dropped")
    List<String> dropped;
}
