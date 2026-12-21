package com.ffroliva.tinyledger.architecture;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * Finds BootUI dependencies that a default build would ship. BootUI is a local developer console that
 * answers on loopback without authentication, so the only place its starter may be declared is the
 * {@code bootui} profile, and only while that profile is opt-in.
 */
final class BootUiPomScan {

    static final String BOOTUI_GROUP = "com.julien-dubois.bootui";
    static final String OPT_IN_PROFILE = "bootui";

    private BootUiPomScan() {}

    /**
     * @return {@code groupId:artifactId} of every BootUI dependency outside the opt-in profile, or inside
     *     that profile when it carries an {@code <activation>} block (which includes
     *     {@code activeByDefault}).
     */
    static List<String> bootUiDependenciesInTheDefaultBuild(InputStream pom) {
        List<String> shipped = new ArrayList<>();
        var dependencies = parse(pom).getElementsByTagName("dependency");
        for (int i = 0; i < dependencies.getLength(); i++) {
            Element dependency = (Element) dependencies.item(i);
            if (!BOOTUI_GROUP.equals(childText(dependency, "groupId"))) continue;
            Element profile = enclosingProfile(dependency);
            boolean optIn = profile != null
                    && OPT_IN_PROFILE.equals(childText(profile, "id"))
                    && firstChild(profile, "activation") == null;
            if (!optIn) shipped.add(BOOTUI_GROUP + ":" + childText(dependency, "artifactId"));
        }
        return shipped;
    }

    private static Document parse(InputStream pom) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(pom);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IllegalArgumentException("pom is not well-formed XML", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Element enclosingProfile(Element element) {
        for (Node node = element.getParentNode(); node instanceof Element parent; node = parent.getParentNode()) {
            if ("profile".equals(parent.getTagName())) return parent;
        }
        return null;
    }

    private static Element firstChild(Element parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element child && name.equals(child.getTagName())) return child;
        }
        return null;
    }

    private static String childText(Element parent, String name) {
        Element child = firstChild(parent, name);
        return child == null ? null : child.getTextContent().trim();
    }
}
