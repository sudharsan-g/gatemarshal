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

    public enum Kind { ACCEPT, CONFIRM, DROP, BASELINE, HELP, UNKNOWN }

    public static final String PREFIX = "/gatemarshal";

    /** Optional drift number ("2" or "#2") followed by the reason. */
    private static final Pattern AS = Pattern.compile("\\s+as\\s+", Pattern.CASE_INSENSITIVE);

    private static final Pattern NUMBER_THEN_REASON = Pattern.compile("^#?(\\d+)(?:\\s+(.*))?$", Pattern.DOTALL);

    Kind kind;
    /** The word after /gatemarshal as typed, e.g. "acept"; null if there was none. */
    String word;
    /** The drift to accept, or null when the comment gave no number. */
    Integer driftNumber;
    /** Why the drift is accepted, or the rule dropped; empty when missing. */
    String reason;
    /** Rule keys to confirm or drop (T30). */
    @lombok.Singular
    java.util.List<String> ruleKeys;
    /** "confirm all": every rule of the PR waiting for confirmation. */
    boolean allRules;
    /** "confirm <key> as <statement>": the rule as the tech lead words it; null to keep Claude's wording. */
    String statement;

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
            case "baseline":
                return AcceptCommand.builder().kind(Kind.BASELINE).word(word).reason("").build();
            case "accept":
                Matcher m = NUMBER_THEN_REASON.matcher(args);
                if (m.matches()) {
                    return AcceptCommand.builder().kind(Kind.ACCEPT).word(word)
                            .driftNumber(Integer.parseInt(m.group(1))).reason(oneLine(m.group(2))).build();
                }
                return AcceptCommand.builder().kind(Kind.ACCEPT).word(word).reason(oneLine(args)).build();
            case "confirm": {
                AcceptCommand.AcceptCommandBuilder confirm = AcceptCommand.builder().kind(Kind.CONFIRM).word(word).reason("");
                Matcher as = AS.matcher(args);
                String keys = args;
                if (as.find()) {
                    keys = args.substring(0, as.start());
                    confirm.statement(oneLine(args.substring(as.end())));
                }
                if (keys.strip().equalsIgnoreCase("all")) {
                    return confirm.allRules(true).build();
                }
                for (String key : keys.strip().split("[\\s,]+")) {
                    if (!key.isBlank()) {
                        confirm.ruleKey(key.replace("`", ""));
                    }
                }
                return confirm.build();
            }
            case "drop": {
                String[] keyAndReason = args.split("\\s+", 2);
                AcceptCommand.AcceptCommandBuilder drop = AcceptCommand.builder().kind(Kind.DROP).word(word)
                        .reason(keyAndReason.length > 1 ? oneLine(keyAndReason[1]) : "");
                if (!keyAndReason[0].isBlank()) {
                    drop.ruleKey(keyAndReason[0].replace("`", ""));
                }
                return drop.build();
            }
            default:
                return AcceptCommand.builder().kind(Kind.UNKNOWN).word(word).reason("").build();
        }
    }

    /**
     * The commands in one comment: each line that starts with /gatemarshal begins one, and the lines
     * after it, up to the next, belong to it. Lets a reviewer accept and confirm in one comment.
     */
    public static java.util.List<String> split(String body) {
        java.util.List<String> commands = new java.util.ArrayList<>();
        StringBuilder current = null;
        for (String line : (body == null ? "" : body).split("\\R")) {
            if (line.strip().toLowerCase(Locale.ROOT).startsWith(PREFIX)) {
                if (current != null) {
                    commands.add(current.toString());
                }
                current = new StringBuilder(line.strip());
            } else if (current != null) {
                current.append('\n').append(line);
            }
        }
        if (current != null) {
            commands.add(current.toString());
        }
        return commands;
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
                + "- `/gatemarshal confirm <rule key>` (or `confirm all`): confirm a rule new to the ledger; each new rule needs a confirm or drop before the merge\n"
                + "- `/gatemarshal confirm <rule key> as <rule in your words>`: confirm a rule, reworded\n"
                + "- `/gatemarshal drop <rule key> <reason>`: drop a rule GateMarshal got wrong\n"
                + "- `/gatemarshal help`: show this list";
    }

    /** The commands on a baseline issue (T39). */
    public static String baselineUsage() {
        return "- `/gatemarshal confirm all`: confirm every rule still waiting\n"
                + "- `/gatemarshal confirm <rule key>`: confirm one rule (or several, separated by spaces)\n"
                + "- `/gatemarshal confirm <rule key> as <rule in your words>`: confirm a rule, reworded\n"
                + "- `/gatemarshal drop <rule key> <reason>`: drop a rule GateMarshal got wrong\n"
                + "- `/gatemarshal baseline`: read the code again; rules still waiting are replaced, confirmed ones are kept\n"
                + "- `/gatemarshal help`: show this list";
    }
}
