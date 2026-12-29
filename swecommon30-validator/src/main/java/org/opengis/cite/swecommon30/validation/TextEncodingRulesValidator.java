package org.opengis.cite.swecommon30.validation;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeConstants;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.namespace.QName;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Checks a text encoded values block against the ABNF grammar of clause 10.3, built from the
 * DataStream, DataArray or Matrix that describes it and carries its TextEncoding, by the tests of
 * conformance class A.18 (/conf/text-encoding-rules).
 */
public class TextEncodingRulesValidator {

    private static final Pattern XS_BOOLEAN = Pattern.compile("true|false|1|0");

    private static final Pattern XS_INT = Pattern.compile("[+-]?[0-9]+");

    private static final Pattern XS_DOUBLE = Pattern
            .compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?|[+-]?INF|NaN");

    private static final Pattern XS_DATE_OR_DATE_TIME = Pattern
            .compile("-?([1-9][0-9]{3,}|0[0-9]{3})-[0-9]{2}-[0-9]{2}"
                    + "(T(([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\\.[0-9]+)?|24:00:00(\\.0+)?))?"
                    + "(Z|[+-]((0[0-9]|1[0-3]):[0-5][0-9]|14:00))?");

    private static final String WHITE_SPACE = "[\\t\\n\\r ]*";

    private static final BigInteger INT_MIN = BigInteger.valueOf(Integer.MIN_VALUE);

    private static final BigInteger INT_MAX = BigInteger.valueOf(Integer.MAX_VALUE);

    private static final Map<String, String> RANGE_SCALARS = Map.of("CategoryRange", "Category",
            "CountRange", "Count", "QuantityRange", "Quantity", "TimeRange", "Time");

    private static final DatatypeFactory DATATYPE_FACTORY;

    static {
        try {
            DATATYPE_FACTORY = DatatypeFactory.newInstance();
        } catch (DatatypeConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private String text;

    private int pos;

    private int tokenStart;

    private String tokenSeparator;

    private String blockSeparator;

    private boolean collapseWhiteSpaces;

    private String decimalSeparator;

    private Pattern tokenSeparatorPattern;

    private Pattern blockSeparatorPattern;

    private List<String> violations;

    private Map<String, String> unchecked;

    /**
     * Reads the values block along its descriptor. Each scalar value of the wrong type is reported
     * and the walk goes on; the first place where the block leaves the grammar is reported and ends
     * the walk, as does a component given by href, which is reported as unchecked. A missing or empty
     * separator is reported as unchecked and nothing is read.
     *
     * @param descriptor DataStream, DataArray or Matrix with a TextEncoding
     * @param text the text encoded values block
     * @param violations receives each place the block breaks the grammar, with its line and column
     * @param unchecked receives each part of the descriptor that could not be followed, with the reason
     */
    public void validate(JsonNode descriptor, String text, List<String> violations, Map<String, String> unchecked) {
        JsonNode encoding = descriptor.path("encoding");
        this.text = text;
        this.pos = 0;
        this.violations = violations;
        this.unchecked = unchecked;
        tokenSeparator = encoding.path("tokenSeparator").asText();
        blockSeparator = encoding.path("blockSeparator").asText();
        collapseWhiteSpaces = encoding.path("collapseWhiteSpaces").asBoolean(true);
        decimalSeparator = encoding.path("decimalSeparator").asText(".");
        tokenSeparatorPattern = separatorPattern(tokenSeparator);
        blockSeparatorPattern = separatorPattern(blockSeparator);

        boolean separatorsUsable = true;
        for (String separator : List.of("tokenSeparator", "blockSeparator")) {
            if (encoding.path(separator).asText().isEmpty()) {
                unchecked.put("encoding " + separator,
                        "missing or empty, so the data block cannot be split into values");
                separatorsUsable = false;
            }
        }
        if (!separatorsUsable) {
            return;
        }

        if (collapseWhiteSpaces) {
            Matcher m = Pattern.compile(WHITE_SPACE).matcher(text);
            m.lookingAt();
            pos = m.end();
        }
        String type = descriptor.path("type").asText();
        try {
            if (atEnd()) {
                mismatch("values", "the values of the " + type);
            }
            if ("DataStream".equals(type)) {
                int i = 0;
                do {
                    value(descriptor.get("elementType"), "values[" + i++ + "]");
                } while (nextBlock("values[" + (i - 1) + "]"));
            } else {
                array(descriptor, "values", blockSeparatorPattern, "block separator '" + escape(blockSeparator) + "'");
                if (nextBlock("values")) {
                    mismatch("after values", "the end of the data after the last element of the " + type);
                }
            }
        } catch (GrammarStop e) {
            // the rest of the block cannot be placed in the grammar
        }
    }

    /** The data component's values, by the rules of clauses 10.3.2 to 10.3.8. */
    private void value(JsonNode component, String location) {
        if (component == null || !component.isObject()) {
            return;
        }
        if (component.has("href")) {
            unchecked.put("descriptor " + component.get("href").asText(), "given by href, which is not resolved, "
                    + "so the values from " + location + " on were not checked");
            throw new GrammarStop();
        }
        String type = component.path("type").asText();
        switch (type) {
        case "Boolean":
        case "Text":
        case "Category":
        case "Count":
        case "Quantity":
        case "Time":
            scalar(type, location);
            break;
        case "CategoryRange":
        case "CountRange":
        case "QuantityRange":
        case "TimeRange":
            scalar(RANGE_SCALARS.get(type), location + "[0]");
            expectToken(location + "[0]");
            scalar(RANGE_SCALARS.get(type), location + "[1]");
            break;
        case "DataRecord":
            record(component, location);
            break;
        case "Vector":
            JsonNode coordinates = component.path("coordinates");
            for (int i = 0; i < coordinates.size(); i++) {
                if (i > 0) {
                    expectToken(location + "." + coordinates.get(i - 1).path("name").asText());
                }
                value(coordinates.get(i), location + "." + coordinates.get(i).path("name").asText());
            }
            break;
        case "DataChoice":
            choice(component, location);
            break;
        case "DataArray":
        case "Matrix":
            array(component, location, tokenSeparatorPattern, "token separator '" + escape(tokenSeparator) + "'");
            break;
        case "Geometry":
            token();
            break;
        default:
            break;
        }
    }

    /** Clause 10.3.4: record-values, with the 'Y' or 'N' flag before an optional field. */
    private void record(JsonNode component, String location) {
        JsonNode fields = component.path("fields");
        String previous = null;
        for (JsonNode field : fields) {
            String fieldLocation = location + "." + field.path("name").asText();
            if (previous != null) {
                expectToken(previous);
            }
            previous = fieldLocation;
            if (field.path("optional").asBoolean(false)) {
                String flag = token();
                if ("N".equals(flag)) {
                    continue;
                }
                if (!"Y".equals(flag)) {
                    pos = tokenStart;
                    mismatch(fieldLocation, "the optional field flag 'Y' or 'N'");
                }
                expectToken(fieldLocation + " flag");
            }
            value(field, fieldLocation);
        }
    }

    /** Clause 10.3.5: choice-values, the selected item's name then its values. */
    private void choice(JsonNode component, String location) {
        Map<String, JsonNode> items = new LinkedHashMap<>();
        for (JsonNode item : component.path("items")) {
            // an item without a name cannot be selected
            if (!item.path("name").asText().isEmpty()) {
                items.put(item.path("name").asText(), item);
            }
        }
        String name = token();
        if (!items.containsKey(name)) {
            pos = tokenStart;
            mismatch(location, "the name of one of the DataChoice's items " + items.keySet());
        }
        expectToken(location + " item name");
        value(items.get(name), location + "." + name);
    }

    /**
     * Clause 10.3.6: fixed-size-array-values when elementCount has a value, otherwise
     * variable-size-array-values, led by the element count.
     */
    private void array(JsonNode component, String location, Pattern separator, String separatorName) {
        String type = component.path("type").asText();
        JsonNode size = component.path("elementCount").path("value");
        boolean fixed = size.isNumber();
        int count;
        if (fixed) {
            if (!size.canConvertToExactIntegral() || size.decimalValue().signum() <= 0
                    || size.decimalValue().compareTo(new BigDecimal(INT_MAX)) > 0) {
                mismatch(location, "the elements of the fixed size " + type + ", but its elementCount " + size
                        + " is not a positive xs:int");
            }
            count = size.intValue();
        } else {
            String token = token();
            if (!XS_INT.matcher(token).matches() || new BigInteger(token).signum() < 0
                    || new BigInteger(token).compareTo(INT_MAX) > 0) {
                pos = tokenStart;
                mismatch(location, "the element count of the variable size " + type + ", a non-negative xs:int");
            }
            count = Integer.parseInt(token.startsWith("+") ? token.substring(1) : token);
        }
        String previous = location + (fixed ? "" : " element count");
        for (int i = 0; i < count; i++) {
            if (!fixed || i > 0) {
                expect(separator, separatorName, previous);
            }
            previous = location + "[" + i + "]";
            value(component.get("elementType"), previous);
        }
    }

    /** Clause 10.3.2: the value's text representation, by the XML schema datatype of its component. */
    private void scalar(String type, String location) {
        String token = token();
        String number = ".".equals(decimalSeparator) ? token : token.replace(decimalSeparator, ".");
        boolean isDouble = (".".equals(decimalSeparator) || !token.contains("."))
                && XS_DOUBLE.matcher(number).matches();
        String expected;
        switch (type) {
        case "Boolean":
            expected = XS_BOOLEAN.matcher(token).matches() ? null : "an xs:boolean";
            break;
        case "Text":
        case "Category":
            expected = token.codePoints().allMatch(TextEncodingRulesValidator::isXmlChar) ? null : "an xs:string";
            break;
        case "Count":
            expected = isInt(token) ? null : "an xs:int";
            break;
        case "Quantity":
            expected = isDouble ? null : "an xs:double";
            break;
        default: // Time
            expected = isDateOrDateTime(number) || isDouble ? null
                    : "an xs:dateTime, xs:date or xs:double";
            break;
        }
        if (expected != null) {
            violations.add(String.format("%s, %s: expected %s for %s; found '%s'", position(tokenStart), location,
                    expected, type, escape(token)));
        }
    }

    private boolean isInt(String token) {
        if (!XS_INT.matcher(token).matches()) {
            return false;
        }
        BigInteger value = new BigInteger(token.startsWith("+") ? token.substring(1) : token);
        return value.compareTo(INT_MIN) >= 0 && value.compareTo(INT_MAX) <= 0;
    }

    private boolean isDateOrDateTime(String token) {
        if (!XS_DATE_OR_DATE_TIME.matcher(token).matches()) {
            return false;
        }
        try {
            // the JDK parser rolls 24:00:00 over to the next day before it checks the date
            QName type = DATATYPE_FACTORY.newXMLGregorianCalendar(token.replace("T24:", "T00:")).getXMLSchemaType();
            return DatatypeConstants.DATETIME.equals(type) || DatatypeConstants.DATE.equals(type);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return false;
        }
    }

    /** Reads up to the next token or block separator, without the white space around it when collapsed. */
    private String token() {
        int end = text.length();
        for (int i = pos; i < text.length(); i++) {
            if (text.startsWith(tokenSeparator, i) || text.startsWith(blockSeparator, i)) {
                end = i;
                break;
            }
        }
        int start = pos;
        if (collapseWhiteSpaces) {
            while (start < end && isWhiteSpace(text.charAt(start))) {
                start++;
            }
            while (end > start && isWhiteSpace(text.charAt(end - 1))) {
                end--;
            }
        }
        tokenStart = start;
        pos = end;
        return text.substring(start, end);
    }

    private void expectToken(String after) {
        expect(tokenSeparatorPattern, "token separator '" + escape(tokenSeparator) + "'", after);
    }

    private void expect(Pattern separator, String name, String after) {
        Matcher m = separator.matcher(text).region(pos, text.length());
        if (!m.lookingAt()) {
            mismatch("after " + after, "the " + name);
        }
        pos = m.end();
    }

    /** Past one element: false at the end of the data, also after a trailing block separator. */
    private boolean nextBlock(String after) {
        if (atEnd()) {
            return false;
        }
        expect(blockSeparatorPattern, "block separator '" + escape(blockSeparator) + "'", after);
        return !atEnd();
    }

    private boolean atEnd() {
        for (int i = pos; i < text.length(); i++) {
            if (!collapseWhiteSpaces || !isWhiteSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private void mismatch(String location, String expected) {
        String found = pos >= text.length() ? "the end of the data"
                : "'" + escape(text.substring(pos, Math.min(pos + 30, text.length())))
                        + (pos + 30 < text.length() ? "..." : "") + "'";
        violations.add(String.format("%s, %s: expected %s; found %s", position(pos), location, expected, found));
        throw new GrammarStop();
    }

    private String position(int offset) {
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return "line " + line + ", column " + (offset - lineStart + 1);
    }

    private Pattern separatorPattern(String separator) {
        return Pattern.compile(collapseWhiteSpaces ? WHITE_SPACE + Pattern.quote(separator) + WHITE_SPACE
                : Pattern.quote(separator));
    }

    private static boolean isWhiteSpace(char c) {
        return c == '\t' || c == '\n' || c == '\r' || c == ' ';
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder();
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r").codePoints()
                .forEach(c -> sb.append(isXmlChar(c) ? new String(Character.toChars(c)) : String.format("\\u%04X", c)));
        return sb.toString();
    }

    /** The Char production of XML 1.0, the characters of xs:string. */
    private static boolean isXmlChar(int c) {
        return c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD)
                || (c >= 0x10000 && c <= 0x10FFFF);
    }

    private static final class GrammarStop extends RuntimeException {

        private static final long serialVersionUID = 1L;

        GrammarStop() {
            super(null, null, false, false);
        }
    }
}
