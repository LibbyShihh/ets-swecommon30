package org.opengis.cite.swecommon30.jsonschema;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.opengis.cite.swecommon30.SuiteAttribute;
import org.opengis.cite.swecommon30.util.JsonUtils;
import org.opengis.cite.swecommon30.validation.JsonEncodingRulesValidator;
import org.opengis.cite.swecommon30.validation.SweCommonJsonSchemaValidator;
import org.testng.Assert;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Conformance tests for conformance class A.14, Simple Encodings JSON Schema
 * (/conf/json-simple-encodings): abstract test A.68.
 *
 * <p>The TestNG workflow remains in the ETS module. The test subject is read through the validator
 * module, and the values are checked by its {@link JsonEncodingRulesValidator}.</p>
 */
public class JsonEncodingRulesAppliedTest {

    private static final List<String> BLOCK_TYPES = List.of("DataArray", "Matrix", "DataStream");

    private final SweCommonJsonSchemaValidator validator = new SweCommonJsonSchemaValidator();

    private final JsonEncodingRulesValidator encodingRules = new JsonEncodingRulesValidator();

    private final ObjectMapper strictMapper = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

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
     * Implements Abstract Test A.68 (/conf/json-simple-encodings/json-encoding-rules-applied).
     */
    @Test(description = "Implements Abstract Test A.68 (/conf/json-simple-encodings/json-encoding-rules-applied)")
    public void jsonEncodingRulesApplied() {
        String abstractTest = "A.68";
        String conformancePath = "/conf/json-simple-encodings/json-encoding-rules-applied";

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

        List<String> reports = new ArrayList<>();
        Map<String, String> unchecked = new LinkedHashMap<>();
        int tested = 0;
        for (String type : BLOCK_TYPES) {
            List<JsonNode> blocks = JsonUtils.findNodesByType(testSubject, type).stream()
                    .filter(block -> "JSONEncoding".equals(block.path("encoding").path("type").asText())
                            && block.has("values"))
                    .collect(Collectors.toList());
            tested += blocks.size();
            for (int i = 0; i < blocks.size(); i++) {
                JsonNode block = blocks.get(i);
                List<String> violations = new ArrayList<>();
                JsonNode values = block.get("values");
                if (values.isObject() && values.has("href")) {
                    values = retrieve(values.get("href").asText(), violations, unchecked);
                }
                if (values != null) {
                    encodingRules.validate(block, values, "values", violations, unchecked);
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
                "The values of the blocks described by a JSONEncoding object do not follow the JSON encoding rules:"
                        + System.lineSeparator() + String.join(System.lineSeparator(), reports)));

        if (!unchecked.isEmpty()) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: A.68 verification is incomplete because these could not be checked:%s%s",
                    abstractTest, conformancePath, System.lineSeparator(),
                    unchecked.entrySet().stream().map(e -> "  " + e.getKey() + ": " + e.getValue())
                            .collect(Collectors.joining(System.lineSeparator()))));
        }

        if (tested == 0) {
            throw new SkipException(String.format(
                    "Test skipped [%s %s]: Not applicable; the test subject contains no DataArray, Matrix or "
                            + "DataStream described by a JSONEncoding object with values.",
                    abstractTest, conformancePath));
        }
    }

    /** The out-of-band data at an http, https or data URL, parsed as JSON; null if it could not be read. */
    private JsonNode retrieve(String href, List<String> violations, Map<String, String> unchecked) {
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
                body = header.endsWith(";base64") ? Base64.getDecoder().decode(data) : percentDecode(data);
            } catch (IllegalArgumentException e) {
                unchecked.put("values " + href, "its data could not be decoded: " + detailMessage(e));
                return null;
            }
        } else if (scheme.equals("http") || scheme.equals("https")) {
            HttpResponse<byte[]> response;
            try {
                HttpRequest request = HttpRequest.newBuilder(new URI(href))
                        .timeout(Duration.ofSeconds(30))
                        .header("Accept", "application/json")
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

        try {
            JsonNode data = strictMapper.readTree(body);
            if (data.isMissingNode()) {
                violations.add("values (from " + href + "): A.82: the data is empty, so it is not valid JSON");
                return null;
            }
            return data;
        } catch (IOException e) {
            violations.add("values (from " + href + "): A.82: the data is not valid JSON (RFC 8259): "
                    + detailMessage(e));
            return null;
        }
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

    /** The bytes of percent-encoded data (RFC 3986 section 2.1), kept as they are so A.82 sees ill-formed UTF-8. */
    private static byte[] percentDecode(String data) {
        byte[] encoded = data.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream decoded = new ByteArrayOutputStream(encoded.length);
        for (int i = 0; i < encoded.length; i++) {
            if (encoded[i] != '%') {
                decoded.write(encoded[i]);
                continue;
            }
            int high = i + 2 < encoded.length ? Character.digit(encoded[i + 1], 16) : -1;
            int low = i + 2 < encoded.length ? Character.digit(encoded[i + 2], 16) : -1;
            if (high < 0 || low < 0) {
                throw new IllegalArgumentException("'%' at position " + i + " is not followed by two hex digits");
            }
            decoded.write(high * 16 + low);
            i += 2;
        }
        return decoded.toByteArray();
    }

    private String detailMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
