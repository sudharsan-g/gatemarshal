package com.gatemarshal.tracker;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class AdfTextTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void paragraphsAndBulletsBecomeLines() {
        String adf = """
                {"type":"doc","version":1,"content":[
                  {"type":"paragraph","content":[{"type":"text","text":"Owner: Kavya Reddy."}]},
                  {"type":"paragraph","content":[{"type":"text","text":"Rules:"}]},
                  {"type":"bulletList","content":[
                    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"Reserve for "},{"type":"text","text":"15 minutes."}]}]},
                    {"type":"listItem","content":[{"type":"paragraph","content":[{"type":"text","text":"Release after."}]}]}
                  ]}
                ]}""";

        assertThat(AdfText.toText(JSON.readTree(adf)))
                .isEqualTo("Owner: Kavya Reddy.\n\nRules:\n\n- Reserve for 15 minutes.\n- Release after.");
    }

    @Test
    void missingOrPlainDescriptionsAreHandled() {
        assertThat(AdfText.toText(null)).isEmpty();
        assertThat(AdfText.toText(JSON.readTree("null"))).isEmpty();
        assertThat(AdfText.toText(JSON.readTree("\" plain text \""))).isEqualTo("plain text");
    }
}
