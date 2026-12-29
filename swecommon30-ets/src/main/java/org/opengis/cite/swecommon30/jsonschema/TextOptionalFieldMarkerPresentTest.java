package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.validation.TextEncodingRulesValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Conformance tests for conformance class A.18, Text Encoding Rules
 * (/conf/text-encoding-rules): abstract test A.92.
 *
 * <p>The values block is read along its descriptor with the validator module's
 * {@link TextEncodingRulesValidator}.</p>
 */
public class TextOptionalFieldMarkerPresentTest {

    private static final Set<String> BLOCK_TYPES = Set.of("DataStream", "DataArray", "Matrix");

    private static final Pattern FLAG_VIOLATION = Pattern.compile(
            "^line \\d+, column \\d+, [^:]*: expected the optional field flag 'Y' or 'N'; found .*", Pattern.DOTALL);

    private static final Pattern GRAMMAR_STOP = Pattern.compile("^line \\d+, column \\d+, [^:]*: expected the .*",
            Pattern.DOTALL);

    private File testSubjectFile;

    /**
     * Obtains the downloaded IUT document file from the suite context.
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
     * Implements Abstract Test A.92 (/conf/text-encoding-rules/optional-field-marker-present).
     *
     * @param testContext TestNG test context
     */
    @Test(description = "Implements Abstract Test A.92 (/conf/text-encoding-rules/optional-field-marker-present)")
    public void optionalFieldMarkerPresent(ITestContext testContext) {
        String abstractTest = "A.92";
        String conformancePath = "/conf/text-encoding-rules/optional-field-marker-present";

        String text;
        try {
            text = new String(Files.readAllBytes(testSubjectFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(executionError(abstractTest, conformancePath,
                    "Unable to read the test subject file: " + detailMessage(e)), e);
        }

        JsonNode descriptor = EncodedValuesDescriptor.readWithExactDecimals(testContext, abstractTest,
                conformancePath);
        if (!BLOCK_TYPES.contains(descriptor.path("type").asText())
                || !"TextEncoding".equals(descriptor.path("encoding").path("type").asText())) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the descriptor declares no TextEncoding for a DataStream, "
                            + "DataArray or Matrix.",
                    abstractTest, conformancePath));
        }
        if (!mayHaveOptionalField(descriptor)) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the descriptor has no field with \"optional\" set to true.",
                    abstractTest, conformancePath));
        }

        List<String> violations = new ArrayList<>();
        Map<String, String> unchecked = new LinkedHashMap<>();
        new TextEncodingRulesValidator().validate(descriptor, text, violations, unchecked);

        List<String> flagViolations = violations.stream().filter(v -> FLAG_VIOLATION.matcher(v).matches())
                .collect(Collectors.toList());
        Assert.assertTrue(flagViolations.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "The sequence of values of an optional field does not start with the 'Y' or 'N' flag:"
                        + System.lineSeparator() + flagViolations.stream().map(line -> "  " + line)
                                .collect(Collectors.joining(System.lineSeparator()))));

        Optional<String> stop = violations.stream().filter(v -> GRAMMAR_STOP.matcher(v).matches()).findFirst();
        if (stop.isPresent()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.92 verification is incomplete because the block leaves the clause 10.3 "
                            + "grammar here, so the optional field flags after it were not checked:%s  %s",
                    abstractTest, conformancePath, System.lineSeparator(), stop.get()));
        }
        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.92 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    unchecked.entrySet().stream().map(e -> "  " + e.getKey() + ": " + e.getValue())
                            .collect(Collectors.joining(System.lineSeparator()))));
        }
    }

    // A component given by href may hide an optional field.
    private boolean mayHaveOptionalField(JsonNode component) {
        if (component == null || !component.isObject()) {
            return false;
        }
        if (component.has("href")) {
            return true;
        }
        for (JsonNode field : component.path("fields")) {
            if (field.path("optional").asBoolean(false) || mayHaveOptionalField(field)) {
                return true;
            }
        }
        for (JsonNode child : component.path("coordinates")) {
            if (mayHaveOptionalField(child)) {
                return true;
            }
        }
        for (JsonNode child : component.path("items")) {
            if (mayHaveOptionalField(child)) {
                return true;
            }
        }
        return mayHaveOptionalField(component.get("elementType"));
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
