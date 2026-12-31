package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.util.JsonUtils;
import org.opengis.cite.swecommon30.validation.BinaryEncodingRefResolver;
import org.opengis.cite.swecommon30.validation.BinaryEncodingRefResolver.Resolution;
import org.opengis.cite.swecommon30.validation.SweCommonJsonSchemaValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Conformance tests for conformance class A.15, Advanced Encodings JSON Schema
 * (/conf/json-advanced-encodings): abstract test A.72.
 *
 * <p>The TestNG workflow remains in the ETS module. Each 'ref' path is followed by the validator
 * module's {@link BinaryEncodingRefResolver}.</p>
 */
public class JsonRefSyntaxValidTest {

    private static final List<String> BLOCK_TYPES = List.of("DataArray", "Matrix", "DataStream");

    private static final String BINARY_ENCODING = "BinaryEncoding";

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
     * Implements Abstract Test A.72 (/conf/json-advanced-encodings/ref-syntax-valid).
     */
    @Test(description = "Implements Abstract Test A.72 (/conf/json-advanced-encodings/ref-syntax-valid)")
    public void refSyntaxValid() {
        String abstractTest = "A.72";
        String conformancePath = "/conf/json-advanced-encodings/ref-syntax-valid";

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

        List<String> violations = new ArrayList<>();
        List<String> unchecked = new ArrayList<>();
        int tested = 0;
        for (String type : BLOCK_TYPES) {
            List<JsonNode> blocks = JsonUtils.findNodesByType(testSubject, type).stream()
                    .filter(block -> BINARY_ENCODING.equals(block.path("encoding").path("type").asText()))
                    .collect(Collectors.toList());
            for (int i = 0; i < blocks.size(); i++) {
                JsonNode block = blocks.get(i);
                JsonNode members = block.get("encoding").path("members");
                if (isNotAnArray(members)) {
                    violations.add(describe(type, block, i, blocks.size()) + " encoding.members is not an array");
                    continue;
                }
                for (int m = 0; m < members.size(); m++) {
                    if (!isComponentOrBlock(members.get(m))) {
                        continue;
                    }
                    tested++;
                    String member = describe(type, block, i, blocks.size()) + " "
                            + describe(members.get(m), m);
                    Resolution resolution = BinaryEncodingRefResolver.resolve(testSubject,
                            block.get("elementType"), members.get(m).get("ref"));
                    if (resolution.getProblem() != null) {
                        violations.add(member + ": " + resolution.getProblem());
                    } else if (resolution.getHref() != null) {
                        unchecked.add(member + ": the path continues past a component given by href ("
                                + resolution.getHref() + "), which is not resolved");
                    } else if (!BinaryEncodingRefResolver.isDataComponent(resolution.getComponent())) {
                        violations.add(member + ": the object the path leads to is not a data component");
                    }
                }
            }
        }

        // An encoding object on its own has no data component tree to follow the paths in.
        if (BINARY_ENCODING.equals(typeNode.asText())) {
            JsonNode members = testSubject.path("members");
            if (isNotAnArray(members)) {
                violations.add("BinaryEncoding members is not an array");
            }
            for (int m = 0; members.isArray() && m < members.size(); m++) {
                if (!isComponentOrBlock(members.get(m))) {
                    continue;
                }
                tested++;
                String member = "BinaryEncoding " + describe(members.get(m), m);
                String problem = BinaryEncodingRefResolver.syntaxProblem(members.get(m).get("ref"));
                if (problem != null) {
                    violations.add(member + ": " + problem);
                } else {
                    unchecked.add(member + ": the document has no data component tree to point into");
                }
            }
        }

        if (!violations.isEmpty()) {
            Assert.fail(dataValidationError(abstractTest, conformancePath,
                    "The test subject has 'ref' paths that do not point to a data component:"
                            + System.lineSeparator() + lines(violations)));
        }
        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.72 verification is incomplete because these 'ref' paths could not be "
                            + "followed to a data component:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(), lines(unchecked)));
        }
        if (tested == 0) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the test subject contains no BinaryEncoding with a "
                            + "Component or Block member.",
                    abstractTest, conformancePath));
        }
    }

    private boolean isNotAnArray(JsonNode members) {
        return !members.isMissingNode() && !members.isArray();
    }

    /** Requirement 72 is about the 'ref' of the "Component" or "Block" object. */
    private boolean isComponentOrBlock(JsonNode member) {
        String type = member.path("type").asText();
        return "Component".equals(type) || "Block".equals(type);
    }

    private String describe(JsonNode member, int index) {
        JsonNode ref = member.get("ref");
        return "encoding.members[" + index + "] (" + member.get("type").asText()
                + (ref == null ? "" : ", ref " + ref) + ")";
    }

    private String lines(List<String> messages) {
        return messages.stream().map(message -> "  " + message)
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
