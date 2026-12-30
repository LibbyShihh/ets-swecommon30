package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.validation.TextEncodingRulesValidator;
import org.opengis.cite.swecommon30.validation.WktGeometryValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Conformance tests for conformance class A.18, Text Encoding Rules
 * (/conf/text-encoding-rules): abstract test A.91.
 *
 * <p>The values block is read along its descriptor with the validator module's
 * {@link TextEncodingRulesValidator}; each geometry value is read with {@link WktGeometryValidator}.</p>
 */
public class TextSeparatorsValidTest {

    private static final Set<String> BLOCK_TYPES = Set.of("DataStream", "DataArray", "Matrix");

    private static final Pattern PROBED_TOKEN = Pattern.compile(
            "^(line \\d+, column \\d+), ([^:]*): expected an xs:double for Quantity; found '(.*)'$", Pattern.DOTALL);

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
     * Implements Abstract Test A.91 (/conf/text-encoding-rules/separators-valid).
     *
     * @param testContext TestNG test context
     */
    @Test(description = "Implements Abstract Test A.91 (/conf/text-encoding-rules/separators-valid)")
    public void separatorsValid(ITestContext testContext) {
        String abstractTest = "A.91";
        String conformancePath = "/conf/text-encoding-rules/separators-valid";

        String text;
        try {
            text = new String(Files.readAllBytes(testSubjectFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(executionError(abstractTest, conformancePath,
                    "Unable to read the test subject file: " + detailMessage(e)), e);
        }

        JsonNode descriptor = EncodedValuesDescriptor.readWithExactDecimals(testContext, abstractTest,
                conformancePath);
        JsonNode encoding = descriptor.path("encoding");
        if (!BLOCK_TYPES.contains(descriptor.path("type").asText())
                || !"TextEncoding".equals(encoding.path("type").asText())) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the descriptor declares no TextEncoding for a DataStream, "
                            + "DataArray or Matrix.",
                    abstractTest, conformancePath));
        }

        boolean collapseWhiteSpaces = encoding.path("collapseWhiteSpaces").asBoolean(true);
        if ((collapseWhiteSpaces ? text.replaceAll("[\\t\\n\\r ]", "") : text).isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the data block holds no values.",
                    abstractTest, conformancePath));
        }

        List<String> violations = new ArrayList<>();
        Map<String, String> unchecked = new LinkedHashMap<>();
        new TextEncodingRulesValidator().validate(descriptor, text, violations, unchecked);
        violations.addAll(invalidGeometries(descriptor, text));

        Assert.assertTrue(violations.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "Invalid or superfluous values were found, so values in the data block may include a separator:"
                        + System.lineSeparator()
                        + violations.stream().map(line -> "  " + line)
                                .collect(Collectors.joining(System.lineSeparator()))));

        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.91 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    unchecked.entrySet().stream().map(e -> "  " + e.getKey() + ": " + e.getValue())
                            .collect(Collectors.joining(System.lineSeparator()))));
        }
    }

    private List<String> invalidGeometries(JsonNode descriptor, String text) {
        // Each Geometry is read as a Quantity with an empty decimal separator, which no token passes,
        // so the validator reports every geometry token with its position.
        ObjectNode probe = descriptor.deepCopy();
        probeGeometries(probe);
        ((ObjectNode) probe.get("encoding")).put("decimalSeparator", "");
        List<String> probed = new ArrayList<>();
        new TextEncodingRulesValidator().validate(probe, text, probed, new LinkedHashMap<>());

        WktGeometryValidator wktValidator = new WktGeometryValidator();
        List<String> invalid = new ArrayList<>();
        for (String violation : probed) {
            Matcher m = PROBED_TOKEN.matcher(violation);
            if (!m.matches() || !isGeometry(resolve(descriptor, m.group(2)))) {
                continue;
            }
            try {
                wktValidator.dimension(unescape(m.group(3)));
            } catch (ParseException e) {
                invalid.add(String.format("%s, %s: expected a WKT geometry for Geometry; found '%s'", m.group(1),
                        m.group(2), m.group(3)));
            }
        }
        return invalid;
    }

    private void probeGeometries(JsonNode component) {
        if (component == null || !component.isObject()) {
            return;
        }
        for (String members : List.of("fields", "coordinates", "items")) {
            JsonNode list = component.path(members);
            for (int i = 0; i < list.size(); i++) {
                if (isGeometry(list.get(i))) {
                    ((ArrayNode) list).set(i, probeFor(list.get(i)));
                } else {
                    probeGeometries(list.get(i));
                }
            }
        }
        JsonNode elementType = component.get("elementType");
        if (isGeometry(elementType)) {
            ((ObjectNode) component).set("elementType", probeFor(elementType));
        } else {
            probeGeometries(elementType);
        }
    }

    private boolean isGeometry(JsonNode component) {
        return component != null && "Geometry".equals(component.path("type").asText());
    }

    private ObjectNode probeFor(JsonNode geometry) {
        return ((ObjectNode) geometry.deepCopy()).put("type", "Quantity");
    }

    /** The component a validator location such as "values[2].detection.geom" points to, or null. */
    private JsonNode resolve(JsonNode descriptor, String location) {
        if (!location.startsWith("values")) {
            return null;
        }
        JsonNode current = descriptor;
        int i = "values".length();
        while (i < location.length() && current != null) {
            if (location.charAt(i) == '[') {
                int end = location.indexOf(']', i);
                if (end < 0) {
                    return null;
                }
                current = current.get("elementType");
                i = end + 1;
            } else if (location.charAt(i) == '.') {
                int end = i + 1;
                while (end < location.length() && location.charAt(end) != '.' && location.charAt(end) != '[') {
                    end++;
                }
                current = member(current, location.substring(i + 1, end));
                i = end;
            } else {
                return null;
            }
        }
        return current;
    }

    private JsonNode member(JsonNode component, String name) {
        for (String members : List.of("fields", "coordinates", "items")) {
            for (JsonNode member : component.path(members)) {
                if (name.equals(member.path("name").asText())) {
                    return member;
                }
            }
        }
        return null;
    }

    private String unescape(String token) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '\\' && i + 1 < token.length()) {
                char next = token.charAt(++i);
                sb.append(next == 't' ? '\t' : next == 'n' ? '\n' : next == 'r' ? '\r' : next);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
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
