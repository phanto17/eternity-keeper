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


package uk.me.mantas.eternity.tests.handlers;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefQueryCallback;
import org.json.JSONObject;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.Settings;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.handlers.SaveSettings;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

public class SaveSettingsTest extends TestHarness {
	@Test
	public void settingsSaved () {
		Environment environment = Environment.getInstance();
		SaveSettings cls = new SaveSettings();
		CefBrowser mockBrowser = mock(CefBrowser.class);
		CefQueryCallback mockCallback = mock(CefQueryCallback.class);
		Optional<File> settingsDirectory = EKUtils.createTempDir(PREFIX);
		assertTrue(settingsDirectory.isPresent());

		File settingsFile = new File(settingsDirectory.get(), "settings.json");
		environment.directory().settingsFile(settingsFile);

		JSONObject settings = Settings.getInstance().json;
		String request = "{\"a\":\"b\",\"c\":\"d\"}";
		cls.onQuery(mockBrowser, 0, request, false, mockCallback);
		verify(mockCallback, timeout(10000)).success("");

		assertEquals("b", settings.getString("a"));
		assertEquals("d", settings.getString("c"));
	}

	@Test
	public void invalidJsonCallsFailureInsteadOfSuccess () {
		final SaveSettings cls = new SaveSettings();
		final CefBrowser mockBrowser = mock(CefBrowser.class);
		final CefQueryCallback mockCallback = mock(CefQueryCallback.class);

		cls.onQuery(mockBrowser, 0, "{not valid json", false, mockCallback);

		org.mockito.Mockito.verify(mockCallback, timeout(10000)).failure(
			org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyString());
		org.mockito.Mockito.verify(mockCallback, org.mockito.Mockito.never())
			.success(org.mockito.ArgumentMatchers.anyString());
	}

	@Test
	public void changingGameLocationResetsPortraitCatalog () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		Environment.getInstance().directory().settingsFile(new File(dir, "settings.json"));
		Settings.initialise();
		uk.me.mantas.eternity.save.PortraitCatalog.useNoCatalog();
		final uk.me.mantas.eternity.save.PortraitCatalog before =
			uk.me.mantas.eternity.save.PortraitCatalog.getInstance();

		final CefQueryCallback callback = mock(CefQueryCallback.class);
		new SaveSettings().onQuery(mock(CefBrowser.class), 0,
			new JSONObject().put("gameLocation", dir.getAbsolutePath()).toString(), false, callback);
		verify(callback, timeout(10000)).success("");

		org.junit.Assert.assertNotSame(
			"PortraitCatalog must be invalidated when gameLocation changes",
			before, uk.me.mantas.eternity.save.PortraitCatalog.getInstance());
	}

	@Test
	public void changingItemDataLocationResetsItemCatalog () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		Environment.getInstance().directory().settingsFile(new File(dir, "settings.json"));
		Settings.initialise();
		uk.me.mantas.eternity.save.ItemCatalog.useNoCatalog();
		final uk.me.mantas.eternity.save.ItemCatalog before =
			uk.me.mantas.eternity.save.ItemCatalog.getInstance();

		final CefQueryCallback callback = mock(CefQueryCallback.class);
		new SaveSettings().onQuery(mock(CefBrowser.class), 0,
			new JSONObject().put("itemDataLocation", dir.getAbsolutePath()).toString(), false, callback);
		verify(callback, timeout(10000)).success("");

		org.junit.Assert.assertNotSame(
			"ItemCatalog must be invalidated when itemDataLocation changes",
			before, uk.me.mantas.eternity.save.ItemCatalog.getInstance());
	}
}
