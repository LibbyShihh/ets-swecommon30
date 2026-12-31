package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.util.JsonUtils;
import org.opengis.cite.swecommon30.validation.OfflineSweCommonJsonSchemaValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.ValidationMessage;

/**
 * Conformance tests for conformance class A.14, Simple Encodings JSON Schema
 * (/conf/json-simple-encodings): abstract test A.67.
 *
 * <p>The TestNG workflow remains in the ETS module. A.67 runs the tests of this conformance class, A.68
 * ({@link JsonEncodingRulesAppliedTest}) and A.69 ({@link TextEncodingRulesAppliedTest}), and validates the encoding
 * object of each block they test with the validator module's offline validator.</p>
 */
public class JsonSimpleEncodingsTest {

    private static final List<String> BLOCK_TYPES = List.of("DataArray", "Matrix", "DataStream");

    private static final String ASSERT_SUFFIX = " expected [true] but found [false]";

    private final OfflineSweCommonJsonSchemaValidator validator = new OfflineSweCommonJsonSchemaValidator();

    private final JsonEncodingRulesAppliedTest jsonEncodingTest = new JsonEncodingRulesAppliedTest();

    private final TextEncodingRulesAppliedTest textEncodingTest = new TextEncodingRulesAppliedTest();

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
        jsonEncodingTest.obtainTestSubject(testContext);
        textEncodingTest.obtainTestSubject(testContext);
    }

    /**
     * Implements Abstract Test A.67 (/conf/json-simple-encodings/encoding-types).
     */
    @Test(description = "Implements Abstract Test A.67 (/conf/json-simple-encodings/encoding-types)")
    public void encodingTypes() {
        String abstractTest = "A.67";
        String conformancePath = "/conf/json-simple-encodings/encoding-types";

        JsonNode testSubject = readTestSubject(abstractTest, conformancePath);
        if (testSubject == null) {
            return;
        }

        if (!testSubject.isObject()) {
            Assert.fail(dataValidationError(abstractTest, conformancePath,
                    "The test subject JSON root must be an object."));
            return;
        }

        JsonNode typeNode = testSubject.get("type");
        if (typeNode == null || !typeNode.isTextual() || typeNode.asText().isBlank()) {
            Assert.fail(dataValidationError(abstractTest, conformancePath,
                    "The test subject must contain a non-empty string root property 'type'."));
            return;
        }

        List<Part> parts = List.of(
                run("A.68 (JSONEncoding blocks)", jsonEncodingTest::jsonEncodingRulesApplied),
                run("A.69 (TextEncoding blocks)", textEncodingTest::textEncodingRulesApplied),
                encodingObjects(testSubject, abstractTest, conformancePath));

        if (parts.stream().anyMatch(part -> part.result == Result.FAIL)) {
            Assert.fail(dataValidationError(abstractTest, conformancePath,
                    "The blocks encoded with JSONEncoding or TextEncoding do not pass the tests in this "
                            + "conformance class:" + System.lineSeparator() + describe(parts)));
        }
        if (parts.stream().anyMatch(part -> part.result == Result.INCOMPLETE)) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.67 verification is incomplete because not every part could be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(), describe(parts)));
        }
        if (parts.stream().allMatch(part -> part.result == Result.NOT_APPLICABLE)) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the test subject contains no DataArray, Matrix or "
                            + "DataStream described by a JSONEncoding object with values or by a TextEncoding "
                            + "object with out-of-band values.%s%s",
                    abstractTest, conformancePath, System.lineSeparator(), describe(parts)));
        }
    }

    private enum Result {
        PASS("PASS"), FAIL("FAIL"), INCOMPLETE("SKIP, verification is incomplete"), NOT_APPLICABLE("N/A");

        private final String label;

        Result(String label) {
            this.label = label;
        }
    }

    private static final class Part {

        private final String name;

        private final Result result;

        private final String message;

        private Part(String name, Result result, String message) {
            this.name = name;
            this.result = result;
            this.message = message;
        }
    }

    private Part run(String name, Runnable test) {
        try {
            test.run();
            return new Part(name, Result.PASS, "");
        } catch (AssertionError e) {
            String message = String.valueOf(e.getMessage());
            if (message.endsWith(ASSERT_SUFFIX)) {
                message = message.substring(0, message.length() - ASSERT_SUFFIX.length());
            }
            return new Part(name, Result.FAIL, message);
        } catch (SkipException e) {
            boolean notApplicable = String.valueOf(e.getMessage()).contains("Not applicable");
            return new Part(name, notApplicable ? Result.NOT_APPLICABLE : Result.INCOMPLETE, e.getMessage());
        }
    }

    /** Validates the encoding object of each block A.68 or A.69 tests against encodings.json. */
    private Part encodingObjects(JsonNode testSubject, String abstractTest, String conformancePath) {
        String name = "encodings.json (the encoding objects of those blocks)";
        List<String> reports = new ArrayList<>();
        int tested = 0;
        for (String type : BLOCK_TYPES) {
            List<JsonNode> blocks = JsonUtils.findNodesByType(testSubject, type).stream()
                    .filter(block -> ("JSONEncoding".equals(block.path("encoding").path("type").asText())
                            && block.has("values"))
                            || ("TextEncoding".equals(block.path("encoding").path("type").asText())
                                    && block.path("values").isObject() && block.path("values").has("href")))
                    .collect(Collectors.toList());
            tested += blocks.size();
            for (int i = 0; i < blocks.size(); i++) {
                Set<ValidationMessage> errors;
                try {
                    errors = validator.validate(blocks.get(i).get("encoding"), "encodings.json");
                } catch (RuntimeException e) {
                    throw new IllegalStateException(executionError(abstractTest, conformancePath,
                            "Unable to load or execute schema 'encodings.json': " + detailMessage(e)), e);
                }
                if (!errors.isEmpty()) {
                    reports.add(describe(type, blocks.get(i), i, blocks.size()) + System.lineSeparator()
                            + errors.stream().map(ValidationMessage::getMessage).distinct().sorted()
                                    .map(message -> "  " + message)
                                    .collect(Collectors.joining(System.lineSeparator())));
                }
            }
        }
        if (tested == 0) {
            return new Part(name, Result.NOT_APPLICABLE, "");
        }
        return reports.isEmpty() ? new Part(name, Result.PASS, "")
                : new Part(name, Result.FAIL, String.join(System.lineSeparator(), reports));
    }

    private String describe(List<Part> parts) {
        return parts.stream()
                .map(part -> part.name + ": " + part.result.label
                        + (part.result == Result.FAIL || part.result == Result.INCOMPLETE
                                ? System.lineSeparator() + part.message.lines().map(line -> "  " + line)
                                        .collect(Collectors.joining(System.lineSeparator()))
                                : ""))
                .collect(Collectors.joining(System.lineSeparator()));
    }

    /** Names one block, so a failure says which one in the document it is about. */
    private String describe(String typeName, JsonNode block, int index, int total) {
        String hint = "";
        for (String key : new String[] { "name", "label", "id" }) {
            if (block.hasNonNull(key) && block.get(key).isTextual()) {
                hint = " (" + key + ": '" + block.get(key).asText() + "')";
                break;
            }
        }
        return typeName + " instance " + (index + 1) + " of " + total + hint + ":";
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
