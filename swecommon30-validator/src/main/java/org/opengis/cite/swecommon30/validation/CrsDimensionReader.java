package org.opengis.cite.swecommon30.validation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * Finds the number of dimensions of the CRS an srs identifies, from its GML definition, the same
 * lookup {@link JsonEncodingRulesValidator} makes for A.89, for abstract test A.94.
 */
public class CrsDimensionReader {

    private static final String GML = "http://www.opengis.net/gml/3.2";

    private static final String XLINK = "http://www.w3.org/1999/xlink";

    // Not ClientUtils.buildClient(): HttpURLConnection never follows an http to https redirect, which
    // the OGC definition server answers with.
    private final HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .proxy(ProxySelector.getDefault())
            .build();

    private final Map<String, Integer> crsDimensions = new HashMap<>();

    private final Map<String, String> crsLookupFailures = new HashMap<>();

    /**
     * The number of axes of the CRS an srs identifies: its gml:axis elements, or those of the
     * coordinate system it references by xlink:href. Each srs is looked up once.
     *
     * @param srs the srs attribute of a Geometry component
     * @return the number of dimensions, or null if it cannot be found; see {@link #failure(String)}
     */
    public Integer dimension(String srs) {
        if (crsDimensions.containsKey(srs) || crsLookupFailures.containsKey(srs)) {
            return crsDimensions.get(srs);
        }
        try {
            URI uri = new URI(srs);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new IOException("not an http or https URI");
            }
            Document crs = fetchGml(uri);
            int axes = crs.getElementsByTagNameNS(GML, "axis").getLength();
            for (Node child = crs.getDocumentElement().getFirstChild(); axes == 0 && child != null;
                    child = child.getNextSibling()) {
                if (child instanceof Element && isCoordinateSystemProperty((Element) child)) {
                    String href = ((Element) child).getAttributeNS(XLINK, "href");
                    if (!href.isEmpty()) {
                        axes = fetchGml(uri.resolve(href)).getElementsByTagNameNS(GML, "axis").getLength();
                    }
                }
            }
            if (axes == 0) {
                throw new IOException("its GML definition lists no gml:axis");
            }
            crsDimensions.put(srs, axes);
            return axes;
        } catch (URISyntaxException | IllegalArgumentException e) {
            crsLookupFailures.put(srs, "not a URI");
        } catch (IOException e) {
            crsLookupFailures.put(srs, detailMessage(e));
        }
        return null;
    }

    /**
     * Why the dimension of an srs could not be found.
     *
     * @param srs an srs for which {@link #dimension(String)} returned null
     * @return the reason, e.g. "no HTTP response from ..." or "HTTP 404 from ..."
     */
    public String failure(String srs) {
        return crsLookupFailures.get(srs);
    }

    /** gml:ellipsoidalCS, gml:cartesianCS and the like, or gml:coordinateSystem. */
    private boolean isCoordinateSystemProperty(Element element) {
        String name = element.getLocalName();
        return GML.equals(element.getNamespaceURI())
                && name != null && (name.endsWith("CS") || name.equals("coordinateSystem"));
    }

    private Document fetchGml(URI uri) throws IOException {
        HttpResponse<byte[]> response;
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/gml+xml, application/xml;q=0.9, text/xml;q=0.8")
                    .GET()
                    .build();
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test execution error: Interrupted while requesting " + uri, e);
        } catch (IOException e) {
            throw new IOException("no HTTP response from " + uri + ": " + detailMessage(e), e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new IOException("HTTP " + response.statusCode() + " from " + uri);
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            // The CRS definition is remote input; no DTD, so no external entities.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(response.body()));
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException("the response from " + uri + " is not XML: " + detailMessage(e), e);
        }
    }

    private String detailMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
