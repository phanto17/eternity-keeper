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

package uk.me.mantas.eternity.tests.handlers;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import uk.me.mantas.eternity.handlers.SaveWriteRequestAdapter;
import uk.me.mantas.eternity.save.SaveWriteCommand;
import uk.me.mantas.eternity.tests.TestHarness;

import java.util.Map;

import static org.junit.Assert.*;

/**
 * Unit tests for {@link SaveWriteRequestAdapter}'s JSON-to-{@link SaveWriteCommand}
 * translation.
 */
public class SaveWriteRequestAdapterTest extends TestHarness {
	private static JSONObject entry (final String value) {
		return new JSONObject().put("value", value);
	}

	private static JSONObject minimalRequest () {
		return new JSONObject()
			.put("savedYet", true)
			.put("saveName", "My Save")
			.put("absolutePath", "C:\\saves\\session 1 Encampment.savegame")
			.put("saveData", new JSONObject().put("currency", 425.5));
	}

	@Test
	public void parsesCharactersGlobalsSuppliesAndTopLevelFields () {
		final JSONObject request = minimalRequest();
		final JSONObject saveData = request.getJSONObject("saveData");
		saveData.put("campingSupplies", 4);
		saveData.put("characters", new JSONArray().put(new JSONObject()
			.put("GUID", "player-guid-1")
			.put("stats", new JSONObject()
				.put("BaseMight", entry("18"))
				.put("OverrideName", entry("Elwyn")))
			.put("portraitPaths", new JSONObject()
				.put("PortraitTextureLargePath", entry("gui/portraits/player/female/elf_lg.png")))
			.put("health", new JSONObject()
				.put("m_isDead", entry("false")))));

		saveData.put("globals", new JSONObject()
			.put("InGameGlobal", new JSONObject()
				.put("GlobalVariables", new JSONObject()
					.put("n_Rep", entry("12")))));

		final SaveWriteCommand cmd = new SaveWriteRequestAdapter().parse(request.toString());

		assertTrue(cmd.isSavedYet());
		assertEquals("My Save", cmd.getSaveName());
		assertEquals("C:\\saves\\session 1 Encampment.savegame", cmd.getAbsolutePath());
		assertEquals(425.5, cmd.getCurrency(), 0.0001);
		assertEquals(Integer.valueOf(4), cmd.getCampingSupplies());

		assertEquals(1, cmd.getCharacters().size());
		final SaveWriteCommand.CharacterUpdate elwyn = cmd.getCharacters().get("player-guid-1");
		assertNotNull(elwyn);
		assertEquals("18", elwyn.getStats().get("BaseMight"));
		assertEquals("Elwyn", elwyn.getStats().get("OverrideName"));
		assertEquals("gui/portraits/player/female/elf_lg.png"
			, elwyn.getPortraitPaths().get("PortraitTextureLargePath"));
		assertEquals("false", elwyn.getHealth().get("m_isDead"));

		final Map<String, Map<String, String>> inGameGlobal = cmd.getGlobals().get("InGameGlobal");
		assertNotNull(inGameGlobal);
		assertEquals("12", inGameGlobal.get("GlobalVariables").get("n_Rep"));
	}

	@Test
	public void handlesAbsentAndNullOptionalSections () {
		final JSONObject request = minimalRequest();
		final SaveWriteCommand absent = new SaveWriteRequestAdapter().parse(request);
		assertNull(absent.getCampingSupplies());
		assertTrue(absent.getCharacters().isEmpty());
		assertTrue(absent.getGlobals().isEmpty());

		request.getJSONObject("saveData").put("campingSupplies", JSONObject.NULL);
		final SaveWriteCommand explicitNull = new SaveWriteRequestAdapter().parse(request);
		assertNull(explicitNull.getCampingSupplies());
	}

	@Test
	public void rejectsMalformedJsonAndMissingRequiredFields () {
		final SaveWriteRequestAdapter adapter = new SaveWriteRequestAdapter();

		try {
			adapter.parse("{bad json");
			fail("expected JSONException");
		} catch (final JSONException expected) {
			// expected
		}

		final JSONObject missingCurrency = minimalRequest();
		missingCurrency.getJSONObject("saveData").remove("currency");
		try {
			adapter.parse(missingCurrency);
			fail("expected JSONException when currency is missing");
		} catch (final JSONException expected) {
			// expected
		}
	}
}
