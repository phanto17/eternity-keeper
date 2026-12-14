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

package uk.me.mantas.eternity.handlers;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.json.JSONException;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.environment.Environment;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Base class for asynchronous JCEF message-router handlers.
 *
 * <p>Enforces three invariants in one place:
 * <ol>
 *   <li>Every handler declares its execution lane explicitly: {@link Lane#WORKER}
 *       for read-only / non-save work off the CEF IPC thread, or {@link Lane#MUTATION}
 *       for anything touching the working save, saves folder, or backups (invariant 9).</li>
 *   <li>Every query is answered at most once and never silently dropped: if
 *       {@link #handle} throws or returns without invoking the callback, the
 *       browser still receives a failure instead of stalling on a spinner (invariant 22).</li>
 *   <li>Shared {@link #onQueryCanceled} logging and optional JSON request/reply
 *       framing via {@link #respondJson}.</li>
 * </ol>
 */
public abstract class BridgeHandler extends CefMessageRouterHandlerAdapter {
	/** Which executor serializes or runs this handler's work. */
	public enum Lane {
		/** Shared background worker pool for read-only lookups and settings I/O. */
		WORKER,
		/** Single-threaded mutation lane for the working save, saves folder, and backups. */
		MUTATION
	}

	protected final Logger logger = Logger.getLogger(getClass());
	private final Lane lane;

	protected BridgeHandler (final Lane lane) {
		this.lane = Objects.requireNonNull(lane, "lane");
	}

	/** The execution lane this handler dispatches its work onto. */
	public final Lane lane () {
		return lane;
	}

	/** Executes the query on this handler's {@link Lane} and answers {@code callback}. */
	protected abstract void handle (String request, CefQueryCallback callback);

	@Override
	public final boolean onQuery (
		final CefBrowser browser
		, final long id
		, final String request
		, final boolean persistent
		, final CefQueryCallback callback) {

		final AtomicBoolean answered = new AtomicBoolean(false);
		final CefQueryCallback tracked = new CefQueryCallback() {
			@Override
			public void success (final String response) {
				if (answered.compareAndSet(false, true)) {
					callback.success(response);
				}
			}

			@Override
			public void failure (final int code, final String message) {
				if (answered.compareAndSet(false, true)) {
					callback.failure(code, message);
				}
			}
		};

		final Environment environment = Environment.getInstance();
		final ExecutorService pool = lane == Lane.MUTATION
			? environment.mutationWorker()
			: environment.workers();

		pool.execute(Answered.to(tracked, () -> {
			handle(request, tracked);
			if (answered.compareAndSet(false, true)) {
				logger.error("%s returned without answering query.%n", getClass().getSimpleName());
				callback.failure(-1
					, "The editor finished without producing a response. eternity.log has the details.");
			}
		}));

		return true;
	}

	@Override
	public void onQueryCanceled (final CefBrowser browser, final long id) {
		logger.error("Query #%d cancelled.%n", id);
	}

	/** Parses a JSON request, invokes {@code answer}, and delivers either JSON or failure. */
	protected final void respondJson (
		final String request
		, final CefQueryCallback callback
		, final Function<JSONObject, JSONObject> answer) {

		final JSONObject json;
		try {
			json = new JSONObject(request);
		} catch (final JSONException e) {
			logger.error("Error parsing JSON request: %s%n", request);
			callback.failure(-1, "Error parsing JSON request.");
			return;
		}

		final String response;
		try {
			response = answer.apply(json).toString();
		} catch (final RuntimeException e) {
			logger.error(e, "Answering %s failed: %s%n", request, e.getMessage());
			callback.failure(-1, "Could not answer: " + e.getMessage());
			return;
		}

		callback.success(response);
	}
}
