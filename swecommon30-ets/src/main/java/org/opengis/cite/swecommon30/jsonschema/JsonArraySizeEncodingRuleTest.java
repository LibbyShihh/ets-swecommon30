package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.validation.JsonEncodingRulesValidator;
import org.opengis.cite.swecommon30.validation.SweCommonJsonSchemaValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Conformance tests for conformance class A.16, General Encoding Rules
 * (/conf/general-encoding-rules): abstract test A.81.
 *
 * <p>The values are decoded by the JSON encoding rules, walking them along their descriptor with
 * the validator module's {@link JsonEncodingRulesValidator}.</p>
 */
public class JsonArraySizeEncodingRuleTest {

    private final SweCommonJsonSchemaValidator validator = new SweCommonJsonSchemaValidator();

    private File testSubjectFile;

    /**
     * Obtains the downloaded IUT document file from the suite context.
     * JSON parsing is intentionally deferred to the individual abstract test so
     * malformed JSON is reported as a data validation failure, not as a setup skip.
     *
     * @param testContext TestNG test context
     */
    @BeforeClass
    public void obtainTestSubject(ITestContext testContext) {
        if (testContext == null || testContext.getSuite() == null) {
            throw new IllegalStateException(
                    "Test execution error: The TestNG suite context is not available.");
        }

        Object subject = testContext.getSuite().getAttribute(SuiteAttribute.TEST_SUBJ_FILE.getName());
        if (!(subject instanceof File)) {
            throw new IllegalStateException(
                    "Test execution error: The IUT file reference is not available in the TestNG suite context.");
        }
        this.testSubjectFile = (File) subject;
    }

    /**
     * Implements Abstract Test A.81 (/conf/general-encoding-rules/array-size-encoding-rule).
     *
     * @param testContext TestNG test context
     */
    @Test(description = "Implements Abstract Test A.81 (/conf/general-encoding-rules/array-size-encoding-rule)")
    public void arraySizeEncodingRule(ITestContext testContext) {
        String abstractTest = "A.81";
        String conformancePath = "/conf/general-encoding-rules/array-size-encoding-rule";

        JsonNode testSubject = readTestSubject(abstractTest, conformancePath);
        if (testSubject == null) {
            return;
        }

        JsonNode descriptor = EncodedValuesDescriptor.read(testContext, abstractTest, conformancePath);

        List<String> arrays = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        Map<String, JsonNode> valuesById = new HashMap<>();
        JsonEncodingRulesValidator encodingRules = new JsonEncodingRulesValidator() {
            @Override
            public void validate(JsonNode component, JsonNode value, String location, List<String> walked,
                    Map<String, String> unchecked) {
                if (component != null && value.isObject()) {
                    for (String members : new String[] { "fields", "coordinates" }) {
                        for (JsonNode member : component.path(members)) {
                            if (member.has("id")) {
                                valuesById.put("#" + member.get("id").asText(),
                                        value.path(member.path("name").asText()));
                            }
                        }
                    }
                }
                if (isVariableSizeArray(component)) {
                    arrays.add(location);
                    String href = component.path("elementCount").path("href").asText(null);
                    JsonNode count = href == null ? null : valuesById.get(href);
                    if (!value.isArray()) {
                        violations.add(String.format("%s: A.81: expects a JSON Array, whose number of elements "
                                + "gives the array size; found %s", location, found(value)));
                    } else if (href != null && (count == null || !count.isNumber())) {
                        unresolved.add(String.format("  %s: elementCount %s does not resolve to a JSON Number in "
                                + "the values", location, href));
                    } else if (href != null && !(count.canConvertToExactIntegral()
                            && count.bigIntegerValue().equals(BigInteger.valueOf(value.size())))) {
                        violations.add(String.format("%s: A.81: elementCount %s gives the array size %s, but the "
                                + "JSON Array has %d elements", location, href, count, value.size()));
                    }
                }
                super.validate(component, value, location, walked, unchecked);
            }
        };
        Map<String, String> unchecked = new LinkedHashMap<>();
        encodingRules.validate(descriptor, testSubject, "values", new ArrayList<>(), unchecked);

        Assert.assertTrue(violations.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "The values of variable size DataArray components do not include a value correctly specifying the "
                        + "array size:" + System.lineSeparator() + violations.stream()
                                .map(line -> "  " + line).collect(Collectors.joining(System.lineSeparator()))));

        // A component given by href may hide arrays; an srs is never needed to decode an array size.
        List<String> incomplete = unchecked.entrySet().stream()
                .filter(e -> e.getKey().startsWith("descriptor "))
                .map(e -> "  " + e.getKey() + ": " + e.getValue())
                .collect(Collectors.toList());
        incomplete.addAll(unresolved);
        if (!incomplete.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.81 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    String.join(System.lineSeparator(), incomplete)));
        }

        if (arrays.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the encoded values contain no value of a variable size "
                            + "DataArray or Matrix component.",
                    abstractTest, conformancePath));
        }
    }

    private boolean isVariableSizeArray(JsonNode component) {
        if (component == null || component.has("href")) {
            return false;
        }
        String type = component.path("type").asText();
        return ("DataArray".equals(type) || "Matrix".equals(type))
                && !component.path("elementCount").path("value").isNumber();
    }

    private String found(JsonNode value) {
        if (value.isObject()) {
            return "a JSON Object with " + value.size() + (value.size() == 1 ? " member" : " members");
        }
        return value.toString();
    }

    private JsonNode readTestSubject(String abstractTest, String conformancePath) {
        try {
            JsonNode testSubject = validator.readJson(testSubjectFile);
            if (testSubject == null || testSubject.isNull()) {
                Assert.fail(dataValidationError(abstractTest, conformancePath,
                        "The test subject is empty or contains a JSON null value."));
                return null;
            }
            return testSubject;
        } catch (JsonProcessingException e) {
            Assert.fail(dataValidationError(abstractTest, conformancePath,
                    "The test subject is not well-formed JSON: " + detailMessage(e)));
            return null;
        } catch (IOException e) {
            throw new IllegalStateException(executionError(abstractTest, conformancePath,
                    "Unable to read the test subject file: " + detailMessage(e)), e);
        }
    }

    private String executionError(String abstractTest, String conformancePath, String detail) {
        return String.format("Test execution error [%s %s]: %s", abstractTest, conformancePath, detail);
    }

    private String dataValidationError(String abstractTest, String conformancePath, String detail) {
        return String.format("Data validation failure [%s %s]: %s", abstractTest, conformancePath, detail);
    }

    private String detailMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
