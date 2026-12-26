package com.gatemarshal.approval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AcceptCommandTests {

    @Test
    void readsTheDriftNumberAndTheReason() {
        AcceptCommand c = AcceptCommand.parse("/gatemarshal accept 2 support finds payments by order number for now");
        assertThat(c.getKind()).isEqualTo(AcceptCommand.Kind.ACCEPT);
        assertThat(c.getDriftNumber()).isEqualTo(2);
        assertThat(c.getReason()).isEqualTo("support finds payments by order number for now");
    }

    @Test
    void takesAHashBeforeTheNumberAndAnyCaseAndSpacing() {
        AcceptCommand c = AcceptCommand.parse("  /GateMarshal  Accept #3   ok for\nthe demo  ");
        assertThat(c.getDriftNumber()).isEqualTo(3);
        assertThat(c.getReason()).isEqualTo("ok for the demo");
    }

    @Test
    void theNumberIsOptional() {
        AcceptCommand c = AcceptCommand.parse("/gatemarshal accept agreed with the PO");
        assertThat(c.getDriftNumber()).isNull();
        assertThat(c.getReason()).isEqualTo("agreed with the PO");
    }

    @Test
    void aMissingReasonIsNoticed() {
        assertThat(AcceptCommand.parse("/gatemarshal accept 2").hasReason()).isFalse();
        assertThat(AcceptCommand.parse("/gatemarshal accept").hasReason()).isFalse();
    }

    @Test
    void helpAndBareCommandShowHelp() {
        assertThat(AcceptCommand.parse("/gatemarshal help").getKind()).isEqualTo(AcceptCommand.Kind.HELP);
        assertThat(AcceptCommand.parse("/gatemarshal").getKind()).isEqualTo(AcceptCommand.Kind.HELP);
    }

    @Test
    void misspeltAndMissingCommandsAreUnknown() {
        assertThat(AcceptCommand.parse("/gatemarshal acept 2 fine").getKind()).isEqualTo(AcceptCommand.Kind.UNKNOWN);
        AcceptCommand reject = AcceptCommand.parse("/gatemarshal reject 1");
        assertThat(reject.getKind()).isEqualTo(AcceptCommand.Kind.UNKNOWN);
        assertThat(reject.getWord()).isEqualTo("reject");
    }
}
