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
import org.json.JSONException;
import org.json.JSONStringer;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.save.ChangesSaver;
import uk.me.mantas.eternity.save.SaveWriteCommand;
import uk.me.mantas.eternity.serializer.WriteRefusedException;

import java.io.IOException;

public class SaveChanges extends BridgeHandler {
	private static final Logger staticLogger = Logger.getLogger(SaveChanges.class);

	public SaveChanges () {
		super(Lane.MUTATION);
	}

	@Override
	protected void handle (final String request, final CefQueryCallback callback) {
		runRequest(request, callback);
	}

	/** Parses a raw Save request and delivers the outcome to {@code callback}. */
	public static void runRequest (final String request, final CefQueryCallback callback) {
		final SaveWriteCommand command;
		try {
			command = new SaveWriteRequestAdapter().parse(request);
		} catch (final JSONException e) {
			callback.failure(-1, jsonError());
			return;
		}

		runSave(command, callback);
	}

	/** Runs {@link ChangesSaver} and translates its outcome onto {@code callback}. */
	public static void runSave (final SaveWriteCommand command, final CefQueryCallback callback) {
		try {
			new ChangesSaver(command).saveChanges();
			callback.success("{\"success\":true}");
		} catch (final JSONException e) {
			callback.failure(-1, jsonError());
		} catch (final WriteRefusedException e) {
			staticLogger.error("Save refused: %s%n", e.getMessage());
			callback.failure(-1, genericError(e.getMessage()));
		} catch (final IOException e) {
			staticLogger.error(e, "IO/Zip Error during save: %s%n", e.toString());
			callback.failure(-1, genericError("IO Error: " + e.toString()));
		} catch (final ChangesSaver.DeserializationException e) {
			staticLogger.error("Unable to deserialize new save.%n");
			callback.failure(-1, deserializationError());
		} catch (final Exception e) {
			staticLogger.error(e, "Unexpected error during save: %s%n", e.toString());
			callback.failure(-1, genericError("Unexpected Error: " + e.toString()));
		}
	}

	public static String jsonError () {
		return new JSONStringer()
			.object()
				.key("error").value("Error parsing JSON request.")
			.endObject()
			.toString();
	}

	public static String ioError () {
		return genericError("Unable to write new save file.");
	}

	public static String genericError (final String message) {
		return new JSONStringer()
			.object()
				.key("error").value(message)
			.endObject()
			.toString();
	}

	public static String deserializationError () {
		return new JSONStringer()
			.object()
				.key("error").value("Unable to deserialize new save file.")
			.endObject()
			.toString();
	}
}
