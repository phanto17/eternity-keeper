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

package uk.me.mantas.eternity.handlers;

import org.cef.callback.CefQueryCallback;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * A read-only query over one of the catalogs, answered on the worker pool.
 *
 * <p>The item, ability and portrait browsers were each the same thirty lines
 * around their own search: hop onto the workers, parse the request, clamp the
 * page window, report a malformed request. Subclasses supply only
 * {@link #answer}, and an exception while answering is reported rather than
 * escaping the worker and leaving the browser waiting for a reply that never
 * comes.
 */
public abstract class CatalogQuery extends BridgeHandler {
	protected CatalogQuery () {
		super(Lane.WORKER);
	}

	/** The reply to a well-formed request. */
	protected abstract JSONObject answer (JSONObject request);

	@Override
	protected final void handle (final String request, final CefQueryCallback callback) {
		respondJson(request, callback, this::answer);
	}

	/** The first row a paged request wants; never before the start. */
	public static int offset (final JSONObject request) {
		return Math.max(0, request.optInt("offset", 0));
	}

	/** How many rows it wants: {@code preferred} unless it says, one to {@code most}. */
	public static int limit (final JSONObject request, final int preferred, final int most) {
		return Math.min(most, Math.max(1, request.optInt("limit", preferred)));
	}

	/** Up to {@code limit} of {@code matches} from {@code offset}, each drawn by {@code row}. */
	public static <T> JSONArray page (
		final List<T> matches, final int offset, final int limit
		, final Function<T, JSONObject> row) {

		final JSONArray rows = new JSONArray();
		for (int i = offset; i < matches.size() && rows.length() < limit; i++) {
			rows.put(row.apply(matches.get(i)));
		}

		return rows;
	}

	/**
	 * A JSON array of any collection. Written when org.json (20141113) took only
	 * a {@code Collection<Object>}; the current one takes {@code Collection<?>},
	 * so this is now a convenience rather than a workaround.
	 */
	public static JSONArray array (final Collection<?> values) {
		final JSONArray array = new JSONArray();
		values.forEach(array::put);
		return array;
	}
}
