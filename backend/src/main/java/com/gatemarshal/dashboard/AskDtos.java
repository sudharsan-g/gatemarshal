package com.gatemarshal.dashboard;

import java.util.List;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

/** Ask the graph (T36): a question about the ledger, answered from its entries with citations. */
public final class AskDtos {

    private AskDtos() {
    }

    /** What the dashboard sends. */
    @Value
    @Builder
    public static class AskRequestDto {
        String question;
    }

    /** One ledger entry Ask can show Claude and cite: a story, a rule, a drift or the trends table. */
    @Value
    @Builder(toBuilder = true)
    public static class AskSourceDto {
        /** Unique, e.g. "story:PAY-9", "rule:payment.max_attempts", "drift:PAY-11:0", "trends". */
        String id;
        /** story, rule, drift or trends. */
        String kind;
        /** What a citation names and the dashboard links to: a story key, a rule key or "trends". */
        String ref;
        /** Short title for the citation list. */
        String label;
        String service;
        /** Everything retrieval matches against and Claude reads. */
        String text;
    }

    /** A source the answer relies on, for the dashboard to link. */
    @Value
    @Builder
    public static class CitationDto {
        /** story, rule or trends. */
        String kind;
        String ref;
        String label;
    }

    @Value
    @Builder
    public static class AskAnswerDto {
        String question;
        /** The answer, citing sources inline as [REF]. */
        String answer;
        /** false when the ledger doesn't say, or Claude didn't answer and this lists the closest entries. */
        boolean answered;
        @Singular
        List<CitationDto> citations;
        /** How many ledger entries were shown to Claude. */
        int sourcesConsidered;
        /** e.g. "Claude via Claude Code (claude-opus-5-6)" or "ledger search only". */
        String engine;
        /** Why Claude was not used, when it wasn't. */
        String note;
    }
}
