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

package uk.me.mantas.eternity.save;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.Settings;
import uk.me.mantas.eternity.environment.AppPaths;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shared JSON loading, list extraction, prefab-key normalization, and data
 * folder lookup for the extracted game-data catalogs.
 */
public final class JsonCatalogFiles {
	private static final Logger logger = Logger.getLogger(JsonCatalogFiles.class);

	private JsonCatalogFiles () {}

	/** Reads a UTF-8 JSON object from {@code file}, logging and returning empty on error. */
	public static Optional<JSONObject> readObject (final File file) {
		if (file == null || !file.isFile()) {
			return Optional.empty();
		}

		try (final Reader reader = new BufferedReader(
			new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {

			return Optional.of(new JSONObject(new JSONTokener(reader)));
		} catch (final Exception e) {
			logger.error("Unable to read '%s': %s%n", file.getAbsolutePath(), e.getMessage());
			return Optional.empty();
		}
	}

	/** Unmodifiable list of strings from {@code array} (empty when {@code array} is null). */
	public static List<String> stringList (final JSONArray array) {
		if (array == null || array.length() == 0) {
			return Collections.emptyList();
		}

		final List<String> values = new ArrayList<>(array.length());
		for (int i = 0; i < array.length(); i++) {
			values.add(array.optString(i, ""));
		}

		return Collections.unmodifiableList(values);
	}

	/** Unmodifiable lower-cased list of strings from {@code array}. */
	public static List<String> lowerStringList (final JSONArray array) {
		if (array == null || array.length() == 0) {
			return Collections.emptyList();
		}

		final List<String> values = new ArrayList<>(array.length());
		for (int i = 0; i < array.length(); i++) {
			values.add(array.optString(i, "").toLowerCase(Locale.ROOT));
		}

		return Collections.unmodifiableList(values);
	}

	/**
	 * Locates the game-data directory containing {@code requiredFile}. An
	 * explicit {@code itemDataLocation} setting takes precedence over the
	 * standard {@link AppPaths#gameDataCandidates()}.
	 */
	public static Optional<File> locateDataDirectory (final String requiredFile) {
		final List<File> candidates = new ArrayList<>();

		try {
			final String configured =
				Settings.getInstance().json.optString("itemDataLocation", "");

			if (configured != null && !configured.isEmpty()) {
				candidates.add(new File(configured));
			}
		} catch (final Exception ignored) {
			// Settings mocked or unavailable; fall through to standard paths.
		}

		candidates.addAll(AppPaths.forThisProcess().gameDataCandidates());

		for (final File candidate : candidates) {
			if (candidate != null && new File(candidate, requiredFile).isFile()) {
				return Optional.of(candidate);
			}
		}

		return Optional.empty();
	}

	/**
	 * Strips any leading directory path and trailing {@code .prefab} extension,
	 * preserving original casing.
	 */
	public static String prefabName (final String pathOrName, final String fallback) {
		if (pathOrName == null || pathOrName.isEmpty()) {
			return fallback;
		}

		final String file = pathOrName.substring(pathOrName.lastIndexOf('/') + 1);
		return file.endsWith(".prefab")
			? file.substring(0, file.length() - ".prefab".length()) : file;
	}

	/** Lower-case catalog key derived from a prefab path or name. */
	public static String prefabKey (final String pathOrName) {
		return prefabName(pathOrName, "").toLowerCase(Locale.ROOT);
	}
}
