package com.gatemarshal.baseline;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** One rule the day-one baseline read from a service's code (T39), checked against the code it cites. */
@Value
@Builder(toBuilder = true)
public class BaselineRuleDto {
    String key;
    String statement;
    /** Every service the rule binds, the read service first. */
    @Singular
    List<String> services;
    String file;
    int startLine;
    int endLine;
    String quote;
    /** The cited lines, for the rule's ledger page. */
    String snippet;
}
