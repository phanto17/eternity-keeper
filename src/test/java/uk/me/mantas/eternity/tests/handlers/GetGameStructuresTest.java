/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2016 the authors.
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

import org.cef.browser.CefBrowser;
import org.cef.callback.CefQueryCallback;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import uk.me.mantas.eternity.handlers.GetGameStructures;
import uk.me.mantas.eternity.serializer.WireSchema;
import uk.me.mantas.eternity.tests.TestHarness;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class GetGameStructuresTest extends TestHarness {
	@Test
	public void onQueryReturnsAllWireSchemaEnums () {
		final CefBrowser mockBrowser = mock(CefBrowser.class);
		final CefQueryCallback mockCallback = mock(CefQueryCallback.class);
		final GetGameStructures handler = new GetGameStructures();

		handler.onQuery(mockBrowser, 0, "true", false, mockCallback);

		final ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
		verify(mockCallback, timeout(10000)).success(captor.capture());

		final JSONObject json = new JSONObject(captor.getValue());
		assertEquals(WireSchema.enumCount(), json.length());

		// Both domain Java enums and declarative wire-schema.json enums must be present.
		final JSONArray classes = json.getJSONArray("uk.me.mantas.eternity.game.CharacterStats$Class");
		assertTrue(classes.length() > 10);
		assertTrue(contains(classes, "Wizard"));
		assertTrue(contains(classes, "Kraken"));

		final JSONArray gender = json.getJSONArray("uk.me.mantas.eternity.game.Gender");
		assertEquals(3, gender.length());
		assertTrue(contains(gender, "Female"));

		final JSONArray difficulty = json.getJSONArray("uk.me.mantas.eternity.game.GameDifficulty");
		assertTrue(contains(difficulty, "PathOfTheDamned"));
		assertTrue(contains(difficulty, "StoryTime"));

		final JSONArray modifiedStat = json.getJSONArray("uk.me.mantas.eternity.game.StatusEffect$ModifiedStat");
		assertTrue(contains(modifiedStat, "Push"));
		assertTrue(contains(modifiedStat, "Initiative"));
	}

	private static boolean contains (final JSONArray arr, final String target) {
		for (int i = 0; i < arr.length(); i++) {
			if (target.equals(arr.getString(i))) {
				return true;
			}
		}

		return false;
	}
}
