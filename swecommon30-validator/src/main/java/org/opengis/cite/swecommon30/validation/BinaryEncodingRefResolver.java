package org.opengis.cite.swecommon30.validation;

import java.util.Arrays;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Follows the 'ref' path of a BinaryEncoding member (Component or Block) to the data component it points to
 * (clause 9.7.1.1), for the tests of conformance class A.15 (/conf/json-advanced-encodings).
 *
 * <p>The root component is the elementType of the block that holds the encoding. A path starts with the root
 * component's name, as in "row/pixel/band1", or with a '/' that stands for the root component, as in "/time".</p>
 */
public final class BinaryEncodingRefResolver {

    private BinaryEncodingRefResolver() {
    }

    /** Where a ref leads: exactly one of the three values is set. */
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

        /** Why the ref points to no component. */
        public String getProblem() {
            return problem;
        }
    }

    /**
     * Follows a ref to its component.
     *
     * @param elementType elementType of the block that holds the encoding, may be null
     * @param ref 'ref' of the Component or Block member, may be null
     * @return the component, or the href or problem that stopped the search
     */
    public static Resolution resolve(JsonNode elementType, JsonNode ref) {
        String syntaxProblem = syntaxProblem(ref);
        if (syntaxProblem != null) {
            return problem(syntaxProblem);
        }
        if (elementType == null || !elementType.isObject()) {
            return problem("the block has no elementType to point into");
        }
        List<String> names = names(ref);
        boolean leadingSlash = ref.asText().startsWith("/");
        boolean startsWithRoot = names.get(0).equals(elementType.path("name").asText());

        Resolution fromRootName = startsWithRoot ? walk(elementType, names.subList(1, names.size())) : null;
        if (!leadingSlash) {
            return startsWithRoot ? fromRootName
                    : problem("the path does not start with the name of the root component, "
                            + describe(elementType));
        }
        Resolution belowRoot = walk(elementType, names);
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
        return names(ref).stream().anyMatch(String::isBlank) ? "the path contains an empty component name" : null;
    }

    private static List<String> names(JsonNode ref) {
        String path = ref.asText();
        return Arrays.asList((path.startsWith("/") ? path.substring(1) : path).split("/", -1));
    }

    private static Resolution walk(JsonNode root, List<String> names) {
        JsonNode component = root;
        for (String name : names) {
            JsonNode child = child(component, name);
            if (child == null) {
                return component.has("href") ? new Resolution(null, component.get("href").asText(), null)
                        : problem("no component named '" + name + "' in " + describe(component));
            }
            component = child;
        }
        return new Resolution(component, null, null);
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
            return name.equals(elementType.path("name").asText()) ? elementType : null;
        default:
            return null;
        }
    }

    private static JsonNode named(JsonNode members, String name) {
        for (JsonNode member : members) {
            if (name.equals(member.path("name").asText())) {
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
