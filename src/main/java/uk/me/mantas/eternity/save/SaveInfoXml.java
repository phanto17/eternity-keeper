/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2015 the authors.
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

package uk.me.mantas.eternity.save;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.io.AtomicFiles;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Single XXE-safe reader and atomic writer for a Pillars of Eternity save's
 * {@code saveinfo.xml}.
 *
 * <p>Every reader and writer across the editor ({@link SaveGameInfo},
 * {@link SaveBackups}, {@link SaveComparison}) goes through this class so DTDs
 * and external entities are always refused, UTF-8 with BOM is handled
 * consistently, and updates are written via an atomic sibling move.
 */
public final class SaveInfoXml {
	private static final String ENTRY_NAME = "saveinfo.xml";

	private SaveInfoXml () {}

	/** Reads every {@code <Simple name="..." value="..."/>} from {@code file}. */
	public static Map<String, String> read (final File file) throws IOException {
		if (file == null || !file.isFile()) {
			throw new IOException("saveinfo.xml does not exist: "
				+ (file == null ? "null" : file.getAbsolutePath()));
		}

		return read(FileUtils.readFileToByteArray(file));
	}

	/** Reads every {@code <Simple name="..." value="..."/>} from raw XML bytes (with or without UTF-8 BOM). */
	public static Map<String, String> read (final byte[] rawBytes) throws IOException {
		final byte[] bytes = EKUtils.removeBOM(rawBytes);
		final Map<String, String> fields = new LinkedHashMap<>();

		final XMLInputFactory factory = XMLInputFactory.newInstance();
		factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);

		try {
			final XMLStreamReader reader =
				factory.createXMLStreamReader(new ByteArrayInputStream(bytes), "UTF-8");

			try {
				while (reader.hasNext()) {
					final int event = reader.next();
					if (event == XMLStreamConstants.DTD) {
						throw new IOException("DOCTYPE declarations are not permitted in saveinfo.xml.");
					}

					if (event == XMLStreamConstants.START_ELEMENT
						&& "Simple".equals(reader.getLocalName())) {

						final String name = reader.getAttributeValue(null, "name");
						final String value = reader.getAttributeValue(null, "value");
						if (name != null && value != null) {
							fields.put(name, value);
						}
					}
				}
			} finally {
				reader.close();
			}
		} catch (final XMLStreamException e) {
			throw new IOException("Unable to parse saveinfo.xml: " + e.getMessage(), e);
		}

		return fields;
	}

	/** Reads {@code saveinfo.xml} directly out of a {@code .savegame} zip archive. */
	public static Map<String, String> readFromArchive (final File saveArchive) throws IOException {
		try (final ZipFile zip = new ZipFile(saveArchive)) {
			final FileHeader header = zip.getFileHeader(ENTRY_NAME);
			if (header == null) {
				throw new IOException(ENTRY_NAME + " is missing from " + saveArchive.getName());
			}

			try (final InputStream in = zip.getInputStream(header)) {
				return read(IOUtils.toByteArray(in));
			}
		}
	}

	/**
	 * Updates {@code UserSaveName} and any existing fields listed in
	 * {@code extraFields}, preserving UTF-8 encoding with BOM and replacing
	 * {@code saveinfoFile} atomically. Fields not already present in the file
	 * are never added.
	 */
	public static void update (
		final File saveinfoFile
		, final String newUserSaveName
		, final Map<String, String> extraFields) throws IOException {

		final byte[] raw = EKUtils.removeBOM(FileUtils.readFileToByteArray(saveinfoFile));
		final Document doc = parseDom(raw);

		final NodeList simples = doc.getElementsByTagName("Simple");
		for (int i = 0; i < simples.getLength(); i++) {
			final Element element = (Element) simples.item(i);
			final String name = element.getAttribute("name");
			if ("UserSaveName".equals(name)) {
				element.setAttribute("value", newUserSaveName == null ? "" : newUserSaveName);
			} else if (extraFields != null && extraFields.containsKey(name)) {
				final String type = element.getAttribute("type");
				element.setAttribute("value", inTheGamesSpelling(type, extraFields.get(name)));
			}
		}

		byte[] serialized = serializeDom(doc, raw.length);
		if (serialized.length == 0) {
			throw new IOException("saveinfo.xml could not be rewritten: nothing was produced.");
		}

		if (serialized[0] != -17) {
			serialized = EKUtils.addBOM(serialized);
		}

		final File temp = AtomicFiles.siblingTemp(saveinfoFile, ".writing");
		try {
			FileUtils.writeByteArrayToFile(temp, serialized, false);
			AtomicFiles.moveReplace(temp, saveinfoFile);
		} finally {
			if (temp.exists() && !temp.delete()) {
				temp.deleteOnExit();
			}
		}
	}

	/**
	 * A value as the game itself writes it: .NET spells Booleans {@code True}
	 * or {@code False}.
	 */
	private static String inTheGamesSpelling (final String type, final String value) {
		if (type == null || !type.startsWith("System.Boolean")) {
			return value;
		}

		if ("true".equalsIgnoreCase(value)) {
			return "True";
		}

		return "false".equalsIgnoreCase(value) ? "False" : value;
	}

	private static Document parseDom (final byte[] utf8Bytes) throws IOException {
		try {
			final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			factory.setXIncludeAware(false);
			factory.setExpandEntityReferences(false);

			final DocumentBuilder builder = factory.newDocumentBuilder();
			return builder.parse(new ByteArrayInputStream(utf8Bytes));
		} catch (final ParserConfigurationException | SAXException e) {
			throw new IOException("saveinfo.xml could not be parsed: " + e.getMessage(), e);
		}
	}

	private static byte[] serializeDom (final Document doc, final int initialCapacity)
		throws IOException {

		final ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(256, initialCapacity));
		try {
			final TransformerFactory factory = TransformerFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			try {
				factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
				factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
			} catch (final IllegalArgumentException ignored) {
				// Not every JAXP implementation supports these attributes.
			}

			final Transformer transformer = factory.newTransformer();
			transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			transformer.transform(new DOMSource(doc), new StreamResult(out));
			return out.toByteArray();
		} catch (final TransformerException e) {
			throw new IOException("saveinfo.xml could not be rewritten: " + e.getMessage(), e);
		}
	}
}
