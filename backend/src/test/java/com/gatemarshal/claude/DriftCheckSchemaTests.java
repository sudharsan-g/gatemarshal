package com.gatemarshal.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Guards prompts/schema.json (T06): the samples must match it, and it must only use what Claude's
 * structured outputs accept, or the API rejects the request.
 */
class DriftCheckSchemaTests {

    private static final Path PROMPTS = Path.of("..", "prompts");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Keywords structured outputs does not support (plus OpenAPI's nullable, which Opus 5.6 rejects). */
    private static final Set<String> UNSUPPORTED = Set.of(
            "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf",
            "minLength", "maxLength", "pattern", "minItems", "maxItems", "uniqueItems",
            "nullable", "if", "then", "else", "oneOf", "not", "patternProperties");

    static Stream<Path> samples() throws IOException {
        return Files.list(PROMPTS.resolve("samples")).filter(p -> p.toString().endsWith(".json")).sorted();
    }

    private static Schema schema() throws IOException {
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        return registry.getSchema(Files.readString(PROMPTS.resolve("schema.json")), InputFormat.JSON);
    }

    @ParameterizedTest
    @MethodSource("samples")
    void sampleMatchesSchema(Path sample) throws IOException {
        List<Error> errors = schema().validate(Files.readString(sample), InputFormat.JSON);
        assertThat(errors).as(sample.getFileName().toString()).isEmpty();
    }

    @Test
    void missingDriftWithoutStoryQuoteIsRejected() throws IOException {
        ObjectNode result = (ObjectNode) JSON.readTree(PROMPTS.resolve("samples/drift.payment-gateway-backoff.json").toFile());
        ObjectNode drift = (ObjectNode) result.withArray("drifts").get(0);
        drift.put("type", "missing");
        drift.putNull("story_quote");
        assertThat(schema().validate(result.toString(), InputFormat.JSON)).isNotEmpty();
    }

    @Test
    void extraDriftWithoutCodeRefIsRejected() throws IOException {
        ObjectNode result = (ObjectNode) JSON.readTree(PROMPTS.resolve("samples/drift.payment-gateway-backoff.json").toFile());
        ObjectNode drift = (ObjectNode) result.withArray("drifts").get(0);
        drift.put("type", "extra");
        drift.putNull("code_ref");
        assertThat(schema().validate(result.toString(), InputFormat.JSON)).isNotEmpty();
    }

    @Test
    void unknownVerdictIsRejected() throws IOException {
        ObjectNode result = (ObjectNode) JSON.readTree(PROMPTS.resolve("samples/no-drift.payment-retry-limit.json").toFile());
        result.put("verdict", "looks_fine");
        assertThat(schema().validate(result.toString(), InputFormat.JSON)).isNotEmpty();
    }

    @Test
    void schemaUsesOnlyStructuredOutputFeatures() throws IOException {
        List<String> problems = new ArrayList<>();
        check(JSON.readTree(PROMPTS.resolve("schema.json").toFile()), "$", problems);
        assertThat(problems).isEmpty();
    }

    /** Every object closes additionalProperties and requires all its properties; no unsupported keywords. */
    private static void check(JsonNode node, String path, List<String> problems) {
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                check(node.get(i), path + "[" + i + "]", problems);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        for (String name : node.propertyNames()) {
            if (UNSUPPORTED.contains(name) && !path.endsWith(".properties")) {
                problems.add(path + ": unsupported keyword '" + name + "'");
            }
        }
        if (node.has("properties")) {
            if (!node.path("additionalProperties").isBoolean() || node.path("additionalProperties").asBoolean()) {
                problems.add(path + ": additionalProperties must be false");
            }
            Set<String> required = new HashSet<>();
            node.path("required").forEach(r -> required.add(r.asString()));
            for (String property : node.path("properties").propertyNames()) {
                if (!required.contains(property)) {
                    problems.add(path + ": property '" + property + "' is not in required");
                }
            }
        }
        for (String name : node.propertyNames()) {
            check(node.get(name), path + "." + name, problems);
        }
    }
}
