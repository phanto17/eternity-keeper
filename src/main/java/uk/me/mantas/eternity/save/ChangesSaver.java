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

import org.apache.commons.io.FileUtils;
import org.json.JSONException;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.Settings;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.environment.WorkingSave;
import uk.me.mantas.eternity.serializer.properties.Property;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Orchestrates persisting scalar and structural modifications from the working
 * save directory into a packaged {@code .savegame} archive, delegating scalar
 * writes to {@link SaveScalarWriter} and cloning/packaging to
 * {@link SaveArchiveService}.
 */
public class ChangesSaver {
	private static final Logger logger = Logger.getLogger(ChangesSaver.class);

	// The handful of settings saveinfo.xml keeps its own copy of, so the load
	// screen agrees with what the save actually contains. GameState is the
	// authority; this just mirrors the values the edit put there.
	private static final String[] SUMMARY_FIELDS = {
		"Difficulty", "TrialOfIron", "TacticalMode"
	};

	private final SaveWriteCommand command;

	/** Creates a writer from an already validated typed command. */
	public ChangesSaver (final SaveWriteCommand command) {
		this.command = Objects.requireNonNull(command, "command");
	}

	/**
	 * Executes the save workflow headlessly without requiring a JCEF callback.
	 *
	 * @return the directory that was packaged into the new {@code .savegame}
	 * @throws JSONException            if the request payload is missing required fields
	 * @throws IOException              if cloning, serializing, backing up, or zipping fails
	 * @throws DeserializationException if {@code MobileObjects.save} cannot be read
	 */
	public File saveChanges () throws IOException, DeserializationException {
		return execute().getWrittenDirectory();
	}

	/** Executes the save workflow and returns typed paths for the adapter. */
	public SaveWriteResult execute () throws IOException, DeserializationException {
		final Environment environment = Environment.getInstance();
		boolean savedYet = command.isSavedYet();

		final WorkingSave working = environment.state().workingSave();
		File saveDirectory = working.written();
		if (savedYet && saveDirectory == null) {
			logger.error(
				"Client claimed we had already saved but "
					+ "server had no record having saved previously.%n");
			savedYet = false;
		}

		// The first Save starts from whatever the managers' Applies left,
		// which is not necessarily the directory the list opened.
		final boolean cloned = !savedYet;
		if (cloned) {
			final File source = working.forReading(new File(command.getAbsolutePath()), false);
			saveDirectory = SaveArchiveService.cloneExtractedSave(
				source, environment.directory().working(), configuredSavesDirectory());
		}

		try {
			final List<Property> written = SaveScalarWriter.write(saveDirectory, command);

			// The load list files a save under its main character's name, read
			// from the summary: after an import of another playthrough's Watcher,
			// or a rename, the summary still had the old one.
			final Map<String, String> summary = summaryFields(command);
			SaveScalarWriter.mainCharacterName(written).ifPresent(name -> summary.put("PlayerName", name));
			SaveGameInfo.updateSaveInfo(saveDirectory, command.getSaveName(), summary);
			redrawPartyThumbnails(saveDirectory, written);
			packageSaveGame(saveDirectory);
		} catch (final IOException | DeserializationException | RuntimeException e) {
			if (cloned) {
				FileUtils.deleteQuietly(saveDirectory);
			}
			throw e;
		}

		if (cloned) {
			working.written(saveDirectory);
		}

		// Undo reaches back to here: what this wrote is in the files an
		// Apply's undo would put back, and would go with them.
		working.history().clear();
		final String savesLocation = Settings.getInstance().json.optString("savesLocation", "");
		return new SaveWriteResult(saveDirectory,
			new File(new File(savesLocation), saveDirectory.getName()));
	}

	/** The file name a save is about to be written under, without creating anything. */
	public static String previewSaveFileName (final String oldSaveAbsolutePath) {
		return SaveArchiveService.previewSaveFileName(
			oldSaveAbsolutePath
			, Environment.getInstance().directory().working()
			, configuredSavesDirectory());
	}

	static void packageSaveGame (final File saveDirectory) throws IOException {
		SaveArchiveService.packageSaveGame(saveDirectory, configuredSavesDirectory());
	}

	static File createNewSaveDirectory (final String oldSaveAbsolutePath) throws IOException {
		return SaveArchiveService.createNewSaveDirectory(
			Environment.getInstance().directory().working()
			, configuredSavesDirectory()
			, oldSaveAbsolutePath);
	}

	private static File configuredSavesDirectory () {
		final String savesLocation = Settings.getInstance().json.optString("savesLocation", "");
		return savesLocation.isEmpty() ? null : new File(savesLocation);
	}

	private static Map<String, String> summaryFields (final SaveWriteCommand command) {
		final Map<String, String> fields = new LinkedHashMap<>();
		for (final Map<String, Map<String, String>> components : command.getGlobals().values()) {
			final Map<String, String> gameState = components.get("GameState");
			if (gameState == null) {
				continue;
			}

			for (final String field : SUMMARY_FIELDS) {
				final String written = gameState.get(field);
				if (written != null && !written.isEmpty()) {
					fields.put(field, written);
				}
			}
		}

		return fields;
	}

	// The game's load list draws a save's party from 0.png, 1.png… inside it:
	// its own snapshot from when it last saved, so after a party or portrait
	// edit it showed the old faces. They are redrawn from what is being
	// written. A thumbnail is never worth failing a Save over.
	private static void redrawPartyThumbnails (
		final File saveDirectory, final List<Property> packets) {

		try {
			final String game = Settings.getInstance().json.optString("gameLocation", "");
			final File gameData = game == null || game.isEmpty()
				? null
				: new File(game, Environment.getInstance().config().pillarsDataDirectory());

			PartyPortraits.refresh(saveDirectory, packets, gameData);
		} catch (final IOException | RuntimeException e) {
			logger.error(e, "Could not redraw the party thumbnails: %s%n", e.getMessage());
		}
	}

	public static class DeserializationException extends Exception {
		DeserializationException () {
			super();
		}
	}
}
