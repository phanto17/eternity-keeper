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


package uk.me.mantas.eternity;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import uk.me.mantas.eternity.environment.Environment;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

public class Settings {
	private static final Logger logger = Logger.getLogger(Settings.class);
	private static Settings instance = null;
	private final File settingsFile;
	public JSONObject json = new JSONObject();

	private Settings () {
		settingsFile = Environment.getInstance().directory().settingsFile();

		try {
			// The data folder does not exist before the first run.
			final File folder = settingsFile.getAbsoluteFile().getParentFile();
			if (folder != null && !folder.isDirectory() && !folder.mkdirs()) {
				logger.error("Unable to create '%s'.%n", folder.getAbsolutePath());
			}

			final boolean fileCreated = settingsFile.createNewFile();
			if (fileCreated) {
				writeBlankJSON();
			} else {
				readSettingsJSON();
			}
		} catch (final IOException e) {
			logger.error("Error processing settings file: %s%n", e.getMessage());
		}
	}

	private void readSettingsJSON () {
		try (final Reader reader =
			new BufferedReader(new InputStreamReader(new FileInputStream(settingsFile), StandardCharsets.UTF_8))) {

			json = new JSONObject(new JSONTokener(reader));
		} catch (final IOException | JSONException e) {
			logger.error("Error reading file '%s': %s%n"
				, settingsFile.getAbsolutePath()
				, e.getMessage());
			json = new JSONObject();
		}
	}

	private void writeBlankJSON () {
		try (final Writer writer =
			new BufferedWriter(
				new OutputStreamWriter(new FileOutputStream(settingsFile), StandardCharsets.UTF_8))) {

			writer.write("{}");
		} catch (final IOException e) {
			logger.error(
				"Unable to write to '%s': %s%n"
				, settingsFile.getAbsolutePath()
				, e.getMessage());
		}
	}

	public synchronized void save () {
		final File target = settingsFile.getAbsoluteFile();
		final File folder = target.getParentFile();
		if (folder != null && !folder.isDirectory() && !folder.mkdirs()) {
			logger.error("Unable to create '%s'.%n", folder.getAbsolutePath());
			return;
		}

		final File temp = new File(folder,
			target.getName() + "." + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".saving");
		try {
			try (final Writer writer = new BufferedWriter(
				new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8))) {

				writer.write(json.toString());
			}

			try {
				Files.move(temp.toPath(), target.toPath()
					, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (final AtomicMoveNotSupportedException e) {
				Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (final IOException e) {
			logger.error("Unable to save settings file: %s%n", e.getMessage());
		} finally {
			if (temp.exists() && !temp.delete()) {
				temp.deleteOnExit();
			}
		}
	}

	public static Settings getInstance () {
		if (instance == null) {
			initialise();
		}

		return instance;
	}

	public static void initialise () {
		instance = new Settings();
	}

	public static void clear () {
		instance = null;
	}
}
