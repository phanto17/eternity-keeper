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


package uk.me.mantas.eternity.handlers;

import org.cef.callback.CefQueryCallback;
import org.json.JSONObject;
import org.json.JSONStringer;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.save.SaveArchiveService;
import uk.me.mantas.eternity.save.SaveGameInfo;
import uk.me.mantas.eternity.save.SavedGameOpener;

import java.io.File;
import java.io.IOException;

/**
 * Opens either an already-unpacked save directory (chosen from the save list)
 * or a {@code .savegame} archive by its path. The page asks only for the
 * former for now; opening a dropped file waits on a way to learn its folder.
 */
public class OpenSavedGame extends BridgeHandler {
	public OpenSavedGame () {
		super(Lane.MUTATION);
	}

	@Override
	protected void handle (final String request, final CefQueryCallback callback) {
		final File requestedFile = new File(request);
		if (!requestedFile.exists()) {
			notExists(callback);
			return;
		}

		// Serialized on the mutation lane: discard any previous working copy,
		// complete extraction, and read the save as one ordered operation so no
		// edit or second open can race with it.
		final Environment environment = Environment.getInstance();
		environment.state().workingSave().opening();

		final SaveArchiveService archives = new SaveArchiveService(
			environment.directory().working(), environment.state().unpacked());
		File saveFolder = requestedFile;
		JSONObject openedSaveInfo = null;

		// A .savegame archive: unpack its tile into a folder of its own,
		// register it in UnpackedSaves, and send its SaveGameInfo along
		// with the opened save.
		if (requestedFile.isFile()
			&& requestedFile.getName().toLowerCase().endsWith(".savegame")) {

			try {
				final SaveGameInfo extracted = archives.stageArchive(requestedFile);
				saveFolder = new File(extracted.absolutePath);
				openedSaveInfo = ListSavedGames.saveInfoToJSONObject(extracted);
			} catch (final SaveArchiveService.SaveArchiveException e) {
				logger.error("Unable to stage archive '%s': %s%n"
					, requestedFile.getAbsolutePath(), e.getMessage());
				unpackError(callback, e.getMessage());
				return;
			}
		}

		// The list unpacked only what it draws; the world state and the
		// areas follow now that the save is wanted.
		try {
			archives.complete(saveFolder);
		} catch (final IOException e) {
			logger.error(e, "Unable to complete save extraction '%s'.%n"
				, saveFolder.getAbsolutePath());
			unpackError(callback, e.getMessage());
			return;
		}

		final SavedGameOpener opener = new SavedGameOpener(saveFolder.getAbsolutePath());
		if (openedSaveInfo != null) {
			opener.with("openedSaveInfo", openedSaveInfo);
		}

		deliver(opener, callback);
	}

	/** Opens {@code opener} and writes either its JSON payload or the protocol error to {@code callback}. */
	public static void deliver (final SavedGameOpener opener, final CefQueryCallback callback) {
		try {
			callback.success(opener.open().toString());
		} catch (final SavedGameOpener.Unreadable e) {
			if (e.isMissing()) {
				notExists(callback);
			} else {
				deserializationError(callback);
			}
		}
	}

	public static void notExists (final CefQueryCallback callback) {
		final String json = new JSONStringer()
			.object()
				.key("error").value("NOT_EXISTS")
			.endObject()
			.toString();

		callback.success(json);
	}

	private static void unpackError (final CefQueryCallback callback, final String reason) {
		final String json = new JSONStringer()
			.object()
				.key("error").value("UNPACK_ERR")
				.key("msg").value(reason)
			.endObject()
			.toString();

		callback.success(json);
	}

	public static void deserializationError (final CefQueryCallback callback) {
		final String json = new JSONStringer()
			.object()
				.key("error").value("DESERIALIZATION_ERR")
			.endObject()
			.toString();

		callback.success(json);
	}
}
