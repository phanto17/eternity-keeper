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

package uk.me.mantas.eternity.tests.save;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.save.AbilityCatalog;
import uk.me.mantas.eternity.save.GameCatalogs;
import uk.me.mantas.eternity.save.IdentityCatalog;
import uk.me.mantas.eternity.save.ItemCatalog;
import uk.me.mantas.eternity.save.JsonCatalogFiles;
import uk.me.mantas.eternity.save.PortraitCatalog;
import uk.me.mantas.eternity.save.StrongholdCatalog;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.Assert.*;

public class GameCatalogsTest extends TestHarness {
	@Test
	public void jsonCatalogFilesReadsObjectAndNormalizesPrefabKeys () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File valid = new File(dir, "sample.json");
		Files.write(valid.toPath(), "{\"k\":\"v\"}".getBytes(StandardCharsets.UTF_8));
		final File corrupt = new File(dir, "corrupt.json");
		Files.write(corrupt.toPath(), "{not-json".getBytes(StandardCharsets.UTF_8));

		final Optional<JSONObject> parsed = JsonCatalogFiles.readObject(valid);
		assertTrue(parsed.isPresent());
		assertEquals("v", parsed.get().getString("k"));
		assertFalse(JsonCatalogFiles.readObject(corrupt).isPresent());
		assertFalse(JsonCatalogFiles.readObject(new File(dir, "missing.json")).isPresent());

		assertEquals(
			Arrays.asList("A", "B")
			, JsonCatalogFiles.stringList(new JSONArray("[\"A\",\"B\"]")));
		assertEquals(
			Arrays.asList("a", "b")
			, JsonCatalogFiles.lowerStringList(new JSONArray("[\"A\",\"B\"]")));
		assertTrue(JsonCatalogFiles.stringList(null).isEmpty());

		assertEquals("Ring_Gauns_Pledge"
			, JsonCatalogFiles.prefabName("Assets/Data/Prefabs/Items/Ring_Gauns_Pledge.prefab", ""));
		assertEquals("ring_gauns_pledge"
			, JsonCatalogFiles.prefabKey("Assets/Data/Prefabs/Items/Ring_Gauns_Pledge.prefab"));
	}

	@Test
	public void resetAllInvalidatesEveryCatalogInstance () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		Files.write(new File(dir, "catalog.json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
		ItemCatalog.useCatalogAt(dir);
		final ItemCatalog beforeItems = ItemCatalog.getInstance();
		final AbilityCatalog beforeAbilities = AbilityCatalog.getInstance();
		final StrongholdCatalog beforeKeep = StrongholdCatalog.getInstance();
		final IdentityCatalog beforeIdentity = IdentityCatalog.getInstance();
		final PortraitCatalog beforePortraits = PortraitCatalog.getInstance();

		GameCatalogs.resetAll();

		assertNotSame(beforeItems, ItemCatalog.getInstance());
		assertNotSame(beforeAbilities, AbilityCatalog.getInstance());
		assertNotSame(beforeKeep, StrongholdCatalog.getInstance());
		assertNotSame(beforeIdentity, IdentityCatalog.getInstance());
		assertNotSame(beforePortraits, PortraitCatalog.getInstance());
	}
}
