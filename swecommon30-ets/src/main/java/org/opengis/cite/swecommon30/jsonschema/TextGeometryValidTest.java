package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.validation.CrsDimensionReader;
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
 * (/conf/text-encoding-rules): abstract test A.94.
 *
 * <p>The values block is read along its descriptor with the validator module's
 * {@link TextEncodingRulesValidator}; each geometry value is read with {@link WktGeometryValidator}.</p>
 */
public class TextGeometryValidTest {

    private static final Set<String> BLOCK_TYPES = Set.of("DataStream", "DataArray", "Matrix");

    private static final Pattern PROBED_TOKEN = Pattern.compile(
            "^(line \\d+, column \\d+), ([^:]*): expected an xs:double for Quantity; found '(.*)'$", Pattern.DOTALL);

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
     * Implements Abstract Test A.94 (/conf/text-encoding-rules/geometry-valid).
     *
     * @param testContext TestNG test context
     */
    @Test(description = "Implements Abstract Test A.94 (/conf/text-encoding-rules/geometry-valid)")
    public void geometryValid(ITestContext testContext) {
        String abstractTest = "A.94";
        String conformancePath = "/conf/text-encoding-rules/geometry-valid";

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

        // Each Geometry is read as a Quantity with an empty decimal separator, which no token passes,
        // so the validator reports every geometry token with its position.
        ObjectNode probe = descriptor.deepCopy();
        Map<JsonNode, JsonNode> probedGeometries = new IdentityHashMap<>();
        probeGeometries(probe, descriptor, probedGeometries);
        ((ObjectNode) probe.get("encoding")).put("decimalSeparator", "");
        List<String> violations = new ArrayList<>();
        Map<String, String> unchecked = new LinkedHashMap<>();
        new TextEncodingRulesValidator().validate(probe, text, violations, unchecked);

        WktGeometryValidator wktValidator = new WktGeometryValidator();
        CrsDimensionReader crsReader = new CrsDimensionReader();
        List<String> geometryViolations = new ArrayList<>();
        int geometries = 0;
        for (String violation : violations) {
            Matcher m = PROBED_TOKEN.matcher(violation);
            if (!m.matches()) {
                continue;
            }
            StringBuilder location = new StringBuilder();
            JsonNode component = probedGeometries.get(resolve(probe, descriptor, m.group(2), location));
            if (component == null) {
                continue;
            }
            geometries++;
            String at = m.group(1) + ", " + location;
            int dimension;
            try {
                dimension = wktValidator.dimension(unescape(m.group(3)));
            } catch (ParseException e) {
                geometryViolations.add(at + ": not a valid two- or three-dimension WKT string: " + e.getMessage());
                continue;
            }
            String srs = component.path("srs").asText();
            Integer crsDimension = crsReader.dimension(srs);
            if (crsDimension == null) {
                unchecked.put("srs " + srs, "the dimension check could not be made: " + crsReader.failure(srs));
            } else if (crsDimension != dimension) {
                geometryViolations.add(String.format("%s: the WKT has %d dimensions, but the CRS %s has %d", at,
                        dimension, srs, crsDimension));
            }
        }

        Assert.assertTrue(geometryViolations.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "The values of Geometry components are not valid WKT strings with as many dimensions as their CRS:"
                        + System.lineSeparator() + geometryViolations.stream().map(line -> "  " + line)
                                .collect(Collectors.joining(System.lineSeparator()))));

        String noResponse = "no HTTP response from ";
        List<String> unreachable = unchecked.entrySet().stream()
                .filter(e -> e.getKey().startsWith("srs ") && e.getValue().contains(noResponse))
                .map(e -> "  Unable to retrieve definition from "
                        + e.getValue().substring(e.getValue().indexOf(noResponse) + noResponse.length()))
                .collect(Collectors.toList());
        Assert.assertTrue(unreachable.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "The CRS definitions of the Geometry components could not be retrieved:" + System.lineSeparator()
                        + String.join(System.lineSeparator(), unreachable)));

        Optional<String> stop = violations.stream().filter(v -> GRAMMAR_STOP.matcher(v).matches()).findFirst();
        if (stop.isPresent()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.94 verification is incomplete because the block leaves the clause 10.3 "
                            + "grammar here, so the geometry values after it were not checked:%s  %s",
                    abstractTest, conformancePath, System.lineSeparator(), stop.get()));
        }
        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.94 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    unchecked.entrySet().stream().map(e -> "  " + e.getKey() + ": " + e.getValue())
                            .collect(Collectors.joining(System.lineSeparator()))));
        }
        if (geometries == 0) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the data block holds no value of a Geometry component.",
                    abstractTest, conformancePath));
        }
    }

    private void probeGeometries(JsonNode component, JsonNode original, Map<JsonNode, JsonNode> probedGeometries) {
        if (component == null || !component.isObject()) {
            return;
        }
        for (String members : List.of("fields", "coordinates", "items")) {
            JsonNode list = component.path(members);
            Set<String> names = new HashSet<>();
            for (int i = 0; i < list.size(); i++) {
                JsonNode member = list.get(i);
                if (isGeometry(member)) {
                    member = probeFor(member);
                    ((ArrayNode) list).set(i, member);
                    probedGeometries.put(member, original.path(members).get(i));
                } else {
                    probeGeometries(member, original.path(members).get(i), probedGeometries);
                }
                // field and coordinate names are not in the data, so an empty or repeated one is replaced by its position
                String name = member.path("name").asText();
                if (!"items".equals(members) && member.isObject() && (name.isEmpty() || !names.add(name))) {
                    ((ObjectNode) member).put("name", "#" + i);
                }
            }
        }
        JsonNode elementType = component.get("elementType");
        if (isGeometry(elementType)) {
            JsonNode probed = probeFor(elementType);
            ((ObjectNode) component).set("elementType", probed);
            probedGeometries.put(probed, original.get("elementType"));
        } else {
            probeGeometries(elementType, original.get("elementType"), probedGeometries);
        }
    }

    private boolean isGeometry(JsonNode component) {
        return component != null && "Geometry".equals(component.path("type").asText());
    }

    private ObjectNode probeFor(JsonNode geometry) {
        return ((ObjectNode) geometry.deepCopy()).put("type", "Quantity");
    }

    /**
     * The probe component a validator location such as "values[2].detection.#1" points to, or null; shown gets the
     * same location with the descriptor's own names.
     */
    private JsonNode resolve(JsonNode probe, JsonNode descriptor, String location, StringBuilder shown) {
        if (!location.startsWith("values")) {
            return null;
        }
        JsonNode current = probe;
        JsonNode original = descriptor;
        int i = "values".length();
        shown.append("values");
        while (i < location.length() && current != null) {
            if (location.charAt(i) == '[') {
                int end = location.indexOf(']', i);
                if (end < 0) {
                    return null;
                }
                current = current.get("elementType");
                original = original.get("elementType");
                shown.append(location, i, end + 1);
                i = end + 1;
            } else if (location.charAt(i) == '.') {
                int end = i + 1;
                while (end < location.length() && location.charAt(end) != '.' && location.charAt(end) != '[') {
                    end++;
                }
                String pointer = member(current, location.substring(i + 1, end));
                if (pointer == null) {
                    return null;
                }
                current = current.at(pointer);
                original = original.at(pointer);
                shown.append('.').append(original.path("name").asText());
                i = end;
            } else {
                return null;
            }
        }
        return current;
    }

    /** The member a location segment names; for a choice, the last item of that name, which the validator selects. */
    private String member(JsonNode component, String name) {
        String pointer = null;
        for (String members : List.of("fields", "coordinates", "items")) {
            JsonNode list = component.path(members);
            for (int i = 0; i < list.size(); i++) {
                if (name.equals(list.get(i).path("name").asText())) {
                    pointer = "/" + members + "/" + i;
                }
            }
        }
        return pointer;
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
