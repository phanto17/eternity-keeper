/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2026 the authors.
 *
 *  Eternity Keeper is free software: you can redistribute it and/or
 *  modify it under the terms of the GNU General Public License as
 *  published by the Free Software Foundation, either version 3 of the
 *  License, or (at your option) any later version.
 *
 *  Eternity Keeper is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package uk.me.mantas.eternity.environment;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * The running Eternity Keeper version, read from the packaged Maven metadata
 * or, when running from unpacked classes in a checkout, from {@code pom.xml}.
 */
public final class AppVersion {
	private static final String POM_PROPERTIES = "/META-INF/maven/uk.me.mantas/eternity/pom.properties";
	private static final String UNKNOWN = "unknown";

	private AppVersion () {}

	public static String current () {
		try (final InputStream stream = AppVersion.class.getResourceAsStream(POM_PROPERTIES)) {
			if (stream != null) {
				final String packaged = fromProperties(stream);
				if (!UNKNOWN.equals(packaged)) {
					return packaged;
				}
			}
		} catch (final IOException ignored) {
		}

		final File home = AppPaths.forThisProcess().home();
		for (final File dir : new File[] {home, home.getParentFile(), new File(".")}) {
			if (dir == null) {
				continue;
			}

			final File pom = new File(dir, "pom.xml");
			if (pom.isFile()) {
				final String version = readPomVersion(pom);
				if (version != null && !version.isEmpty()) {
					return version;
				}
			}
		}

		return UNKNOWN;
	}

	/** Reads the {@code version} entry from a {@code pom.properties} stream. */
	public static String fromProperties (final InputStream stream) throws IOException {
		if (stream == null) {
			return UNKNOWN;
		}

		final Properties properties = new Properties();
		properties.load(stream);
		final String version = properties.getProperty("version", "").trim();
		return version.isEmpty() ? UNKNOWN : version;
	}

	private static String readPomVersion (final File pom) {
		try {
			final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);

			final Document doc = factory.newDocumentBuilder().parse(pom);
			final Element root = doc.getDocumentElement();
			if (root == null) {
				return null;
			}

			final NodeList children = root.getChildNodes();
			for (int i = 0; i < children.getLength(); i++) {
				final Node node = children.item(i);
				if (node.getNodeType() == Node.ELEMENT_NODE && "version".equals(node.getNodeName())) {
					final String text = node.getTextContent();
					return text == null ? null : text.trim();
				}
			}
		} catch (final Exception ignored) {
		}

		return null;
	}
}
