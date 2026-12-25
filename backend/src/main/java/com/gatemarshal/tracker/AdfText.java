package com.gatemarshal.tracker;

import tools.jackson.databind.JsonNode;

/**
 * Turns a Jira description or comment (Atlassian Document Format) into plain text: one line per
 * paragraph or heading, "- " before each bullet, a blank line between blocks.
 */
public final class AdfText {

    private AdfText() {
    }

    public static String toText(JsonNode doc) {
        if (doc == null || doc.isMissingNode() || doc.isNull()) {
            return "";
        }
        if (doc.isString()) {
            return doc.asString().strip();
        }
        StringBuilder out = new StringBuilder();
        blocks(doc.path("content"), out, "");
        return out.toString().strip();
    }

    private static void blocks(JsonNode content, StringBuilder out, String prefix) {
        for (JsonNode node : content) {
            String type = node.path("type").asString("");
            switch (type) {
                case "bulletList", "orderedList" -> {
                    for (JsonNode item : node.path("content")) {
                        blocks(item.path("content"), out, "- ");
                    }
                    out.append('\n');
                }
                case "paragraph", "heading" -> {
                    String line = inline(node.path("content")).strip();
                    if (!line.isEmpty()) {
                        out.append(prefix).append(line).append('\n');
                    }
                    if (prefix.isEmpty()) {
                        out.append('\n');
                    }
                }
                case "codeBlock" -> out.append(inline(node.path("content"))).append("\n\n");
                default -> blocks(node.path("content"), out, prefix);
            }
        }
    }

    private static String inline(JsonNode content) {
        StringBuilder line = new StringBuilder();
        for (JsonNode node : content) {
            switch (node.path("type").asString("")) {
                case "text" -> line.append(node.path("text").asString(""));
                case "hardBreak" -> line.append('\n');
                case "mention" -> line.append(node.path("attrs").path("text").asString(""));
                default -> line.append(inline(node.path("content")));
            }
        }
        return line.toString();
    }
}
