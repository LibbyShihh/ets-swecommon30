package org.opengis.cite.swecommon30.validation;

import java.text.ParseException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a geometry value as a Two-Dimension or Three-Dimension Geometry WKT, the BNF of clauses
 * 7.2.2 and 7.2.3 of OGC 06-103r4, without the 'M' coordinate, for abstract test A.94.
 */
public class WktGeometryValidator {

    private static final List<Pattern> NUMBERS = List.of(
            Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?"),
            Pattern.compile("[+-]?([0-9]+,[0-9]*|,[0-9]+)([eE][+-]?[0-9]+)?"));

    private static final Pattern WORD = Pattern.compile("[A-Za-z]+");

    private static final Set<String> GEOMETRIES = Set.of("point", "linestring", "polygon", "triangle",
            "polyhedralsurface", "tin", "multipoint", "multilinestring", "multipolygon", "geometrycollection");

    private String wkt;

    private int pos;

    private Boolean threeDimension;

    private int furthest;

    private String furthestExpected;

    private interface Part {
        void read() throws ParseException;
    }

    /**
     * Reads a WKT string.
     *
     * @param wkt the geometry value
     * @return 2 for a Two-Dimension Geometry WKT, 3 for a Three-Dimension Geometry WKT
     * @throws ParseException where the string leaves the grammar, with its character offset
     */
    public int dimension(String wkt) throws ParseException {
        this.wkt = wkt;
        this.pos = 0;
        this.threeDimension = null;
        taggedText(GEOMETRIES, "a geometry keyword");
        skipWhiteSpace();
        if (pos < wkt.length()) {
            throw error("the end of the WKT");
        }
        return threeDimension ? 3 : 2;
    }

    /** A tagged text: the keyword, 'Z' for a Three-Dimension Geometry WKT, then the text of that geometry. */
    private void taggedText(Set<String> keywords, String expected) throws ParseException {
        skipWhiteSpace();
        int start = pos;
        String keyword = word().toLowerCase(Locale.ROOT);
        if (!keywords.contains(keyword)) {
            pos = start;
            throw error(expected);
        }
        skipWhiteSpace();
        int markerStart = pos;
        String marker = word().toLowerCase(Locale.ROOT);
        if (marker.equals("m") || marker.equals("zm")) {
            pos = markerStart;
            throw new ParseException(String.format("at character %d: the 'M' coordinate is not allowed; found %s",
                    pos + 1, found()), pos);
        }
        boolean z = marker.equals("z");
        if (!z) {
            pos = markerStart;
        }
        if (threeDimension == null) {
            threeDimension = z;
        } else if (threeDimension != z) {
            throw error(threeDimension ? "'Z' after " + keyword.toUpperCase(Locale.ROOT) + ", as on the outer geometry"
                    : "no 'Z', as the outer geometry has two dimensions");
        }
        text(keyword);
    }

    private void text(String keyword) throws ParseException {
        switch (keyword) {
        case "point":
            emptyOr(() -> pointList(true));
            break;
        case "linestring":
            lineStringText();
            break;
        case "polygon":
        case "triangle":
            polygonText();
            break;
        case "polyhedralsurface":
        case "tin":
        case "multipolygon":
            emptyOr(() -> list(this::polygonText));
            break;
        case "multipoint":
            emptyOr(() -> list(() -> text("point")));
            break;
        case "multilinestring":
            emptyOr(() -> list(this::lineStringText));
            break;
        default: // geometrycollection
            emptyOr(() -> list(() -> taggedText(GEOMETRIES, "a geometry keyword")));
            break;
        }
    }

    private void lineStringText() throws ParseException {
        emptyOr(() -> pointList(false));
    }

    private void polygonText() throws ParseException {
        emptyOr(() -> list(this::lineStringText));
    }

    private void emptyOr(Part part) throws ParseException {
        skipWhiteSpace();
        int start = pos;
        if (word().equalsIgnoreCase("empty")) {
            return;
        }
        pos = start;
        part.read();
    }

    private void list(Part item) throws ParseException {
        expect('(');
        item.read();
        while (true) {
            skipWhiteSpace();
            if (pos < wkt.length() && wkt.charAt(pos) == ',') {
                pos++;
                item.read();
            } else if (pos < wkt.length() && wkt.charAt(pos) == ')') {
                pos++;
                return;
            } else {
                throw error("',' or ')'");
            }
        }
    }

    /**
     * '(' point {',' point}* ')', or '(' point ')' when single. A comma is also a decimal point (clause 7.2.1),
     * so every reading of the commas is tried.
     */
    private void pointList(boolean single) throws ParseException {
        expect('(');
        furthest = -1;
        Deque<Integer> starts = new ArrayDeque<>(List.of(pos));
        Set<Integer> seen = new HashSet<>(starts);
        while (!starts.isEmpty()) {
            for (int end : pointEnds(starts.poll())) {
                int next = skip(end);
                if (next < wkt.length() && wkt.charAt(next) == ')') {
                    pos = next + 1;
                    return;
                }
                if (!single && next < wkt.length() && wkt.charAt(next) == ',') {
                    if (seen.add(next + 1)) {
                        starts.add(next + 1);
                    }
                } else {
                    fail(next, single ? "')'" : "',' or ')'");
                }
            }
        }
        pos = furthest;
        throw error(furthestExpected);
    }

    /** The positions where x y, or x y z in a Three-Dimension Geometry WKT, can end. */
    private Set<Integer> pointEnds(int start) {
        Set<Integer> ends = numberEnds(skip(start));
        for (int i = 1; i < (threeDimension ? 3 : 2); i++) {
            Set<Integer> next = new HashSet<>();
            for (int end : ends) {
                int s = skip(end);
                if (s == end) {
                    fail(end, "white space then a number");
                } else {
                    next.addAll(numberEnds(s));
                }
            }
            ends = next;
        }
        return ends;
    }

    private Set<Integer> numberEnds(int start) {
        Set<Integer> ends = new HashSet<>();
        for (Pattern number : NUMBERS) {
            Matcher m = number.matcher(wkt).region(start, wkt.length());
            if (m.lookingAt()) {
                ends.add(m.end());
            }
        }
        if (ends.isEmpty()) {
            fail(start, "a number");
        }
        return ends;
    }

    private void fail(int at, String expected) {
        if (at >= furthest) {
            furthest = at;
            furthestExpected = expected;
        }
    }

    private void expect(char c) throws ParseException {
        skipWhiteSpace();
        if (pos >= wkt.length() || wkt.charAt(pos) != c) {
            throw error("'" + c + "'");
        }
        pos++;
    }

    private String word() {
        Matcher m = WORD.matcher(wkt).region(pos, wkt.length());
        if (!m.lookingAt()) {
            return "";
        }
        pos = m.end();
        return m.group();
    }

    private void skipWhiteSpace() {
        pos = skip(pos);
    }

    private int skip(int i) {
        while (i < wkt.length() && Character.isWhitespace(wkt.charAt(i))) {
            i++;
        }
        return i;
    }

    private ParseException error(String expected) {
        return new ParseException(String.format("at character %d: expected %s; found %s", pos + 1, expected, found()),
                pos);
    }

    private String found() {
        if (pos >= wkt.length()) {
            return "the end of the WKT";
        }
        return "'" + wkt.substring(pos, Math.min(pos + 20, wkt.length())) + (pos + 20 < wkt.length() ? "..." : "")
                + "'";
    }
}
