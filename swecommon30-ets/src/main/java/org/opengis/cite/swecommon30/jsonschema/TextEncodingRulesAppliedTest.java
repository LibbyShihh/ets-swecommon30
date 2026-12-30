package org.opengis.cite.swecommon30.jsonschema;

import java.io.File;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.util.JsonUtils;
import org.opengis.cite.swecommon30.validation.CrsDimensionReader;
import org.opengis.cite.swecommon30.validation.TextEncodingRulesValidator;
import org.opengis.cite.swecommon30.validation.WktGeometryValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Conformance tests for conformance class A.14, Simple Encodings JSON Schema
 * (/conf/json-simple-encodings): abstract test A.69.
 *
 * <p>The TestNG workflow remains in the ETS module. The out-of-band values are read along their block with the
 * validator module's {@link TextEncodingRulesValidator}; each geometry value is read with
 * {@link WktGeometryValidator}.</p>
 */
public class TextEncodingRulesAppliedTest {

    private static final List<String> BLOCK_TYPES = List.of("DataArray", "Matrix", "DataStream");

    private static final Pattern PROBED_TOKEN = Pattern.compile(
            "^(line \\d+, column \\d+), ([^:]*): expected an xs:double for Quantity; found '(.*)'$", Pattern.DOTALL);

    // a default mapper would round an elementCount of 2.0000000000000001 to 2
    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .proxy(ProxySelector.getDefault())
            .build();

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
     * Implements Abstract Test A.69 (/conf/json-simple-encodings/text-encoding-rules-applied).
     */
    @Test(description = "Implements Abstract Test A.69 (/conf/json-simple-encodings/text-encoding-rules-applied)")
    public void textEncodingRulesApplied() {
        String abstractTest = "A.69";
        String conformancePath = "/conf/json-simple-encodings/text-encoding-rules-applied";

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

        WktGeometryValidator wktValidator = new WktGeometryValidator();
        CrsDimensionReader crsReader = new CrsDimensionReader();
        List<String> reports = new ArrayList<>();
        Map<String, String> unchecked = new LinkedHashMap<>();
        int tested = 0;
        for (String type : BLOCK_TYPES) {
            List<JsonNode> blocks = JsonUtils.findNodesByType(testSubject, type).stream()
                    .filter(block -> "TextEncoding".equals(block.path("encoding").path("type").asText())
                            && block.path("values").isObject() && block.path("values").has("href"))
                    .collect(Collectors.toList());
            tested += blocks.size();
            for (int i = 0; i < blocks.size(); i++) {
                JsonNode block = blocks.get(i);
                List<String> violations = new ArrayList<>();
                String text = retrieve(block.get("values").get("href").asText(), violations, unchecked);
                if (text != null) {
                    new TextEncodingRulesValidator().validate(block, text, violations, unchecked);
                    violations.addAll(geometryViolations(block, text, wktValidator, crsReader, unchecked));
                }
                if (!violations.isEmpty()) {
                    reports.add(describe(type, block, i, blocks.size()) + System.lineSeparator()
                            + violations.stream().map(line -> "  " + line)
                                    .collect(Collectors.joining(System.lineSeparator())));
                }
            }
        }

        String noResponse = "no HTTP response from ";
        unchecked.entrySet().removeIf(e -> {
            if (e.getKey().startsWith("srs ") && e.getValue().contains(noResponse)) {
                reports.add("Unable to retrieve definition from "
                        + e.getValue().substring(e.getValue().indexOf(noResponse) + noResponse.length()));
                return true;
            }
            return false;
        });

        Assert.assertTrue(reports.isEmpty(), dataValidationError(abstractTest, conformancePath,
                "The values of the blocks described by a TextEncoding object do not follow the text encoding rules:"
                        + System.lineSeparator() + String.join(System.lineSeparator(), reports)));

        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.69 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    unchecked.entrySet().stream().map(e -> "  " + e.getKey() + ": " + e.getValue())
                            .collect(Collectors.joining(System.lineSeparator()))));
        }

        if (tested == 0) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the test subject contains no DataArray, Matrix or "
                            + "DataStream described by a TextEncoding object with out-of-band values.",
                    abstractTest, conformancePath));
        }
    }

    /** Each geometry value that is not a WKT string with as many dimensions as its CRS, with its position. */
    private List<String> geometryViolations(JsonNode block, String text, WktGeometryValidator wktValidator,
            CrsDimensionReader crsReader, Map<String, String> unchecked) {
        // Each Geometry is read as a Quantity with an empty decimal separator, which no token passes,
        // so the validator reports every geometry token with its position.
        ObjectNode probe = block.deepCopy();
        Map<JsonNode, JsonNode> probedGeometries = new IdentityHashMap<>();
        probeGeometries(probe, block, probedGeometries);
        ((ObjectNode) probe.get("encoding")).put("decimalSeparator", "");
        List<String> violations = new ArrayList<>();
        new TextEncodingRulesValidator().validate(probe, text, violations, new LinkedHashMap<>());

        List<String> geometryViolations = new ArrayList<>();
        for (String violation : violations) {
            Matcher m = PROBED_TOKEN.matcher(violation);
            if (!m.matches()) {
                continue;
            }
            StringBuilder location = new StringBuilder();
            JsonNode component = probedGeometries.get(resolve(probe, block, m.group(2), location));
            if (component == null) {
                continue;
            }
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
        return geometryViolations;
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

    /** The out-of-band data at an http, https or data URL, read as UTF-8 text; null if it could not be read. */
    private String retrieve(String href, List<String> violations, Map<String, String> unchecked) {
        String scheme = href.contains(":") ? href.substring(0, href.indexOf(':')).toLowerCase(Locale.ROOT) : "";
        byte[] body;
        if (scheme.equals("data")) {
            int comma = href.indexOf(',');
            if (comma < 0) {
                unchecked.put("values " + href, "is not a data URL, as it has no comma");
                return null;
            }
            String header = href.substring("data:".length(), comma).toLowerCase(Locale.ROOT);
            String data = href.substring(comma + 1);
            try {
                body = header.endsWith(";base64") ? Base64.getDecoder().decode(data)
                        : URLDecoder.decode(data.replace("+", "%2B"), StandardCharsets.UTF_8)
                                .getBytes(StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                unchecked.put("values " + href, "its data could not be decoded: " + detailMessage(e));
                return null;
            }
        } else if (scheme.equals("http") || scheme.equals("https")) {
            HttpResponse<byte[]> response;
            try {
                HttpRequest request = HttpRequest.newBuilder(new URI(href))
                        .timeout(Duration.ofSeconds(30))
                        .GET()
                        .build();
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                violations.add("Unable to retrieve values from " + href + ": " + detailMessage(e));
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Test execution error: Interrupted while requesting " + href, e);
            } catch (URISyntaxException | IllegalArgumentException e) {
                unchecked.put("values " + href, "is not a URI: " + detailMessage(e));
                return null;
            }
            if (response.statusCode() != 200) {
                unchecked.put("values " + href, "answered HTTP " + response.statusCode());
                return null;
            }
            body = response.body();
        } else {
            unchecked.put("values " + href, "is not an http, https or data URL, so the values were not retrieved");
            return null;
        }
        return new String(body, StandardCharsets.UTF_8);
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
            JsonNode testSubject = objectMapper.readTree(testSubjectFile);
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
