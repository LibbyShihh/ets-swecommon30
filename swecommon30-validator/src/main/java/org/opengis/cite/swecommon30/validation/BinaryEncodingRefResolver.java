package org.opengis.cite.swecommon30.validation;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Follows the 'ref' path of a BinaryEncoding member (Component or Block) to the data component it points to
 * (clause 9.7.1.1), for the tests of conformance class A.15 (/conf/json-advanced-encodings).
 *
 * <p>The root component is the elementType of the block that holds the encoding. A path starts with the root
 * component's name, as in "row/pixel/band1", or with a '/' that stands for the root component, as in "/time".</p>
 */
public final class BinaryEncodingRefResolver {

    /** The types of AnyComponent in sweCommon.json, each with the properties its schema requires. */
    private static final Map<String, List<String>> REQUIRED_PROPERTIES = Map.ofEntries(
            Map.entry("Boolean", List.of("definition", "label")),
            Map.entry("Count", List.of("definition", "label")),
            Map.entry("Quantity", List.of("definition", "label", "uom")),
            Map.entry("Time", List.of("definition", "label", "uom")),
            Map.entry("Category", List.of("definition", "label")),
            Map.entry("Text", List.of("definition", "label")),
            Map.entry("CountRange", List.of("definition", "label")),
            Map.entry("QuantityRange", List.of("definition", "label", "uom")),
            Map.entry("TimeRange", List.of("definition", "label", "uom")),
            Map.entry("CategoryRange", List.of("definition", "label")),
            Map.entry("DataRecord", List.of("fields")),
            Map.entry("Vector", List.of("definition", "referenceFrame", "label", "coordinates")),
            Map.entry("DataArray", List.of("elementType")),
            Map.entry("Matrix", List.of("elementType")),
            Map.entry("DataChoice", List.of("items")),
            Map.entry("Geometry", List.of("srs", "definition", "label")));

    /** NameToken in basicTypes.json. */
    private static final Pattern NAME_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9_\\-]*");

    private BinaryEncodingRefResolver() {
    }

    /**
     * Where a ref leads: one of the three values is set, or both the component and the problem when the path has a
     * name that is not a NameToken but still leads to a component.
     */
    public static final class Resolution {

        private final JsonNode component;

        private final String href;

        private final String problem;

        private Resolution(JsonNode component, String href, String problem) {
            this.component = component;
            this.href = href;
            this.problem = problem;
        }

        /** The component the ref points to. */
        public JsonNode getComponent() {
            return component;
        }

        /** The href of the component the path continues past, which is not resolved. */
        public String getHref() {
            return href;
        }

        /** Why the ref points to no component, or which name in it is not valid. */
        public String getProblem() {
            return problem;
        }
    }

    /**
     * Follows a ref to its component. An href to an id of the same document is followed, any other href is not opened.
     *
     * @param document root of the document, where the ids are looked up
     * @param elementType elementType of the block that holds the encoding, may be null
     * @param ref 'ref' of the Component or Block member, may be null
     * @return the component, or the href or problem that stopped the search; an invalid name is always a problem
     */
    public static Resolution resolve(JsonNode document, JsonNode elementType, JsonNode ref) {
        String syntaxProblem = syntaxProblem(ref);
        if (ref == null || !ref.isTextual()) {
            return problem(syntaxProblem);
        }
        Resolution followed = follow(document, elementType, ref);
        return syntaxProblem == null ? followed : new Resolution(followed.component, null, syntaxProblem);
    }

    private static Resolution follow(JsonNode document, JsonNode elementType, JsonNode ref) {
        if (elementType == null || !elementType.isObject()) {
            return problem("the block has no elementType to point into");
        }
        List<String> names = names(ref);
        boolean leadingSlash = ref.asText().startsWith("/");
        boolean startsWithRoot = names.get(0).equals(elementType.path("name").textValue());

        Resolution fromRootName = startsWithRoot
                ? walk(document, elementType, names.subList(1, names.size())) : null;
        if (!leadingSlash) {
            return startsWithRoot ? fromRootName
                    : problem("the path does not start with the name of the root component, "
                            + describe(elementType));
        }
        Resolution belowRoot = walk(document, elementType, names);
        if (fromRootName == null || belowRoot.component != null) {
            return belowRoot;
        }
        return fromRootName.component == null && belowRoot.href != null ? belowRoot : fromRootName;
    }

    /**
     * Checks that a ref is a '/' separated list of names, without looking for the component.
     *
     * @param ref 'ref' of the Component or Block member, may be null
     * @return what is wrong with the ref, or null when it is such a list
     */
    public static String syntaxProblem(JsonNode ref) {
        if (ref == null) {
            return "the ref is missing";
        }
        if (!ref.isTextual()) {
            return "the ref is not a string";
        }
        for (String name : names(ref)) {
            if (name.isBlank()) {
                return "the path contains an empty component name";
            }
            if (!NAME_TOKEN.matcher(name).matches()) {
                return "'" + name + "' is not a valid component name";
            }
        }
        return null;
    }

    /**
     * Tells whether a node is a data component, written in place or given by href.
     *
     * @param node node a ref leads to
     * @return true for one of the component types, or for an object with a usable href
     */
    public static boolean isDataComponent(JsonNode node) {
        return REQUIRED_PROPERTIES.containsKey(node.path("type").asText()) || isGivenByHref(node);
    }

    /**
     * Tells whether a node only links to its component. A 'type' next to the href does not change that, unless the
     * node is a complete component.
     *
     * @param node node a ref leads to
     * @return true for an object with a usable href that is not a complete component itself
     */
    public static boolean isGivenByHref(JsonNode node) {
        return node.path("href").isTextual() && !node.get("href").asText().isBlank() && !isComplete(node);
    }

    private static boolean isComplete(JsonNode node) {
        List<String> required = REQUIRED_PROPERTIES.get(node.path("type").asText());
        return required != null && required.stream().allMatch(node::has);
    }

    private static List<String> names(JsonNode ref) {
        String path = ref.asText();
        return Arrays.asList((path.startsWith("/") ? path.substring(1) : path).split("/", -1));
    }

    private static Resolution walk(JsonNode document, JsonNode root, List<String> names) {
        JsonNode component = followLocalHref(document, root);
        if (component == null) {
            return unknownId(root);
        }
        boolean isCoordinate = false;
        for (String name : names) {
            JsonNode child = isGivenByHref(component) ? null : child(component, name);
            if (child == null) {
                // A Vector coordinate is a Count, Quantity or Time, so nothing can be below it.
                return isGivenByHref(component) && !isCoordinate
                        ? new Resolution(null, component.get("href").asText(), null)
                        : problem("no component named '" + name + "' in " + describe(component));
            }
            isCoordinate = "Vector".equals(component.path("type").asText());
            component = followLocalHref(document, child);
            if (component == null) {
                return unknownId(child);
            }
        }
        return new Resolution(component, null, null);
    }

    /** Returns the component itself unless its href is a '#id', and null when the '#id' leads to no component. */
    private static JsonNode followLocalHref(JsonNode document, JsonNode component) {
        Set<String> visited = new HashSet<>();
        JsonNode target = component;
        while (target != null && isGivenByHref(target) && target.get("href").asText().startsWith("#")) {
            String id = decode(target.get("href").asText().substring(1));
            target = visited.add(id) ? componentWithId(document, id) : null;
        }
        return target;
    }

    /** Percent-decodes a URI fragment, where a '+' is not a space. A malformed fragment is returned as it is. */
    private static String decode(String fragment) {
        try {
            return URLDecoder.decode(fragment.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return fragment;
        }
    }

    private static JsonNode componentWithId(JsonNode document, String id) {
        for (JsonNode node : document.findParents("id")) {
            if (id.equals(node.get("id").textValue()) && isDataComponent(node)) {
                return node;
            }
        }
        return null;
    }

    private static Resolution unknownId(JsonNode component) {
        return problem(describe(component) + " has the href '" + component.get("href").asText()
                + "', which leads to no component in the document");
    }

    private static JsonNode child(JsonNode component, String name) {
        switch (component.path("type").asText()) {
        case "DataRecord":
            return named(component.path("fields"), name);
        case "Vector":
            return named(component.path("coordinates"), name);
        case "DataChoice":
            return named(component.path("items"), name);
        case "DataArray":
        case "Matrix":
            JsonNode elementType = component.path("elementType");
            return name.equals(elementType.path("name").textValue()) ? elementType : null;
        default:
            return null;
        }
    }

    private static JsonNode named(JsonNode members, String name) {
        for (JsonNode member : members) {
            if (name.equals(member.path("name").textValue())) {
                return member;
            }
        }
        return null;
    }

    private static Resolution problem(String problem) {
        return new Resolution(null, null, problem);
    }

    private static String describe(JsonNode component) {
        return component.path("type").asText("component") + " '" + component.path("name").asText() + "'";
    }
}
