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
import uk.me.mantas.eternity.serializer.WireSchema;

import java.util.List;
import java.util.Map;

/**
 * Exposes all known game enum constant lists to the UI (for Raw/Globals
 * dropdowns and Identity pickers), backed directly by {@link WireSchema}
 * without classpath scanning or reflection.
 */
public class GetGameStructures extends BridgeHandler {
	public GetGameStructures () {
		super(Lane.WORKER);
	}

	@Override
	protected void handle (final String request, final CefQueryCallback callback) {
		final JSONObject json = new JSONObject();
		for (final Map.Entry<String, List<String>> entry : WireSchema.allEnumNamesByTypeKey().entrySet()) {
			json.put(entry.getKey(), entry.getValue().toArray(new String[0]));
		}

		callback.success(json.toString());
	}
}
