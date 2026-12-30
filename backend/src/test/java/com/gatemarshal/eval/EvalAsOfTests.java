package com.gatemarshal.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gatemarshal.tracker.StoryDto;
import com.gatemarshal.tracker.StorySummaryDto;

/** T43: a case sees the epic as it was, not siblings that merged after its story. */
class EvalAsOfTests {

    private static final StoryDto PAY_7 = StoryDto.builder().key("PAY-7").summary("Limit payment retries to 3").epicKey("PAY-5")
            .sibling(StorySummaryDto.builder().key("PAY-9").summary("Back off on payment gateway timeouts").build())
            .sibling(StorySummaryDto.builder().key("PAY-11").summary("Show the decline reason to the customer").build())
            .build();

    @Test
    void siblingsMergedLaterAreLeftOut() {
        StoryDto asOf = EvalRunner.asOf(PAY_7, Set.of("PAY-7", "PAY-8", "PAY-9", "PAY-11"));

        assertThat(asOf.getSiblings()).isEmpty();
        assertThat(asOf.getEpicKey()).isEqualTo("PAY-5");
    }

    @Test
    void siblingsAlreadyMergedStay() {
        assertThat(EvalRunner.asOf(PAY_7, Set.of("PAY-11")).getSiblings()).extracting(StorySummaryDto::getKey)
                .containsExactly("PAY-9");
        // "end of sprint 7": nothing is rewound.
        assertThat(EvalRunner.asOf(PAY_7, Set.of()).getSiblings()).hasSize(2);
    }
}
