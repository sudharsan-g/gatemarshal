package com.gatemarshal.approval;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.Builder;
import lombok.Value;

/**
 * A {@code /gatemarshal ...} comment, read as one of the commands GateMarshal knows:
 * {@code accept [drift number] <reason>} or {@code help}. Anything else is {@link Kind#UNKNOWN}.
 * There is deliberately no {@code reject}: a drift blocks the merge until it is fixed or accepted.
 */
@Value
@Builder
public class AcceptCommand {

    public enum Kind { ACCEPT, HELP, UNKNOWN }

    public static final String PREFIX = "/gatemarshal";

    /** Optional drift number ("2" or "#2") followed by the reason. */
    private static final Pattern NUMBER_THEN_REASON = Pattern.compile("^#?(\\d+)(?:\\s+(.*))?$", Pattern.DOTALL);

    Kind kind;
    /** The word after /gatemarshal as typed, e.g. "acept"; null if there was none. */
    String word;
    /** The drift to accept, or null when the comment gave no number. */
    Integer driftNumber;
    /** Why the drift is accepted; empty when missing. */
    String reason;

    public static AcceptCommand parse(String body) {
        String text = body == null ? "" : body.strip();
        if (!text.toLowerCase(Locale.ROOT).startsWith(PREFIX)) {
            return AcceptCommand.builder().kind(Kind.UNKNOWN).reason("").build();
        }
        String rest = text.substring(PREFIX.length()).strip();
        if (rest.isEmpty()) {
            return AcceptCommand.builder().kind(Kind.HELP).reason("").build();
        }
        String[] parts = rest.split("\\s+", 2);
        String word = parts[0];
        String args = parts.length > 1 ? parts[1].strip() : "";
        switch (word.toLowerCase(Locale.ROOT)) {
            case "help":
                return AcceptCommand.builder().kind(Kind.HELP).word(word).reason("").build();
            case "accept":
                Matcher m = NUMBER_THEN_REASON.matcher(args);
                if (m.matches()) {
                    return AcceptCommand.builder().kind(Kind.ACCEPT).word(word)
                            .driftNumber(Integer.parseInt(m.group(1))).reason(oneLine(m.group(2))).build();
                }
                return AcceptCommand.builder().kind(Kind.ACCEPT).word(word).reason(oneLine(args)).build();
            default:
                return AcceptCommand.builder().kind(Kind.UNKNOWN).word(word).reason("").build();
        }
    }

    public boolean hasReason() {
        return reason != null && !reason.isBlank();
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    /** The commands, for replies to unknown or incomplete commands. */
    public static String usage() {
        return "- `/gatemarshal accept <drift number> <reason>`: accept a drift (reviewers only, a reason is required)\n"
                + "- `/gatemarshal help`: show this list";
    }
}
