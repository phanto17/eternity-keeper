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

package uk.me.mantas.eternity.tests.save;

import net.lingala.zip4j.ZipFile;
import org.apache.commons.io.FileUtils;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.save.SaveInfoXml;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class SaveInfoXmlTest extends TestHarness {
	@Test
	public void readsSimpleFieldsFromFixture () throws Exception {
		final File fixture = new File(getClass().getResource("/SaveGameInfoTest.saveinfo.xml").toURI());
		final Map<String, String> fields = SaveInfoXml.read(fixture);

		assertEquals("Elenor", fields.get("PlayerName"));
		assertEquals("Encampment", fields.get("SceneTitle"));
		assertEquals("1", fields.get("Chapter"));
		assertEquals("False", fields.get("TrialOfIron"));
		assertEquals("Hard", fields.get("Difficulty"));
		assertEquals("Start", fields.get("UserSaveName"));
	}

	@Test
	public void rejectsDoctypeAndExternalEntities () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File evil = new File(dir, "saveinfo.xml");
		final String xxe =
			"<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
			+ "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///C:/Windows/win.ini\">]>\n"
			+ "<Complex name=\"Root\"><Properties>"
			+ "<Simple name=\"PlayerName\" value=\"&xxe;\" />"
			+ "</Properties></Complex>";

		Files.write(evil.toPath(), xxe.getBytes(StandardCharsets.UTF_8));

		try {
			SaveInfoXml.read(evil);
			fail("read must reject DOCTYPE/XXE payloads");
		} catch (final IOException expected) {
			// rejected
		}

		try {
			SaveInfoXml.update(evil, "Safe", new LinkedHashMap<>());
			fail("update must reject DOCTYPE/XXE payloads");
		} catch (final IOException expected) {
			// rejected
		}
	}

	@Test
	public void updatesExistingFieldsAtomicallyWithUtf8AndBom () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File file = new File(dir, "saveinfo.xml");
		FileUtils.copyFile(
			new File(getClass().getResource("/SaveGameInfoTest.saveinfo.xml").toURI()), file);

		final Map<String, String> extras = new LinkedHashMap<>();
		extras.put("Difficulty", "StoryTime");
		extras.put("TrialOfIron", "true");
		extras.put("NonExistentField", "ignored");

		SaveInfoXml.update(file, "Zapis ĄĘŁŻÓćń", extras);

		final byte[] raw = Files.readAllBytes(file.toPath());
		assertEquals("UTF-8 BOM preserved", -17, raw[0]);

		final Map<String, String> after = SaveInfoXml.read(file);
		assertEquals("Zapis ĄĘŁŻÓćń", after.get("UserSaveName"));
		assertEquals("StoryTime", after.get("Difficulty"));
		assertEquals("True", after.get("TrialOfIron"));
		assertFalse("must not invent absent fields", after.containsKey("NonExistentField"));
	}

	@Test
	public void readsDirectlyFromSaveArchive () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File fixture = new File(getClass().getResource("/SaveGameInfoTest.saveinfo.xml").toURI());
		final File saveinfo = new File(dir, "saveinfo.xml");
		FileUtils.copyFile(fixture, saveinfo);

		final File archive = new File(dir, "test.savegame");
		try (final ZipFile zip = new ZipFile(archive)) {
			zip.addFile(saveinfo);
		}

		final Map<String, String> fields = SaveInfoXml.readFromArchive(archive);
		assertEquals("Start", fields.get("UserSaveName"));
		assertEquals("Encampment", fields.get("SceneTitle"));
	}
}
