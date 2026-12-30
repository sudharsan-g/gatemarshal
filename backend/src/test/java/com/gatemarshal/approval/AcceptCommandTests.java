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
    void confirmTakesKeysAllOrARewording() {
        AcceptCommand keys = AcceptCommand.parse("/gatemarshal confirm `confirmation.transaction_id`, confirmation.card_last4_only");
        assertThat(keys.getKind()).isEqualTo(AcceptCommand.Kind.CONFIRM);
        assertThat(keys.getRuleKeys()).containsExactly("confirmation.transaction_id", "confirmation.card_last4_only");
        assertThat(AcceptCommand.parse("/gatemarshal confirm ALL").isAllRules()).isTrue();
        AcceptCommand as = AcceptCommand.parse("/gatemarshal confirm confirmation.transaction_id AS The ID is txn- plus\nthe order number");
        assertThat(as.getRuleKeys()).containsExactly("confirmation.transaction_id");
        assertThat(as.getStatement()).isEqualTo("The ID is txn- plus the order number");
        assertThat(AcceptCommand.parse("/gatemarshal confirm").getRuleKeys()).isEmpty();
    }

    @Test
    void dropTakesAKeyAndAReason() {
        AcceptCommand drop = AcceptCommand.parse("/gatemarshal drop confirmation.card_last4_only not a business rule");
        assertThat(drop.getKind()).isEqualTo(AcceptCommand.Kind.DROP);
        assertThat(drop.getRuleKeys()).containsExactly("confirmation.card_last4_only");
        assertThat(drop.getReason()).isEqualTo("not a business rule");
        assertThat(AcceptCommand.parse("/gatemarshal drop x.y").hasReason()).isFalse();
    }

    @Test
    void aCommentIsSplitIntoItsCommands() {
        assertThat(AcceptCommand.split("/gatemarshal accept 1 a\n/gatemarshal confirm x.y as two\nlines\n\n/GATEMARSHAL help"))
                .containsExactly("/gatemarshal accept 1 a", "/gatemarshal confirm x.y as two\nlines\n", "/GATEMARSHAL help");
        assertThat(AcceptCommand.split("/gatemarshal accept 2 a reason\nover two lines")).containsExactly("/gatemarshal accept 2 a reason\nover two lines");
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

    @Test
    void baselineIsACommand() {
        assertThat(AcceptCommand.parse("/gatemarshal baseline").getKind()).isEqualTo(AcceptCommand.Kind.BASELINE);
    }
}
