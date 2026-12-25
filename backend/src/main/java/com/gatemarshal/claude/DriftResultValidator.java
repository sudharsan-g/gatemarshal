package com.gatemarshal.claude;

import java.util.List;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

/** Checks Claude's answer against prompts/schema.json before GateMarshal uses it. */
public class DriftResultValidator {

    private final Schema schema;

    public DriftResultValidator(String schemaJson) {
        this.schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schemaJson, InputFormat.JSON);
    }

    /** Empty when the JSON matches; otherwise one message per problem. Throws nothing on bad JSON: that is a problem too. */
    public List<String> problems(String json) {
        try {
            return schema.validate(json, InputFormat.JSON).stream().map(Error::toString).toList();
        } catch (RuntimeException e) {
            return List.of("not valid JSON: " + e.getMessage());
        }
    }
}
