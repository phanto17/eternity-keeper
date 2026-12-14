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

package uk.me.mantas.eternity.tests.handlers;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefQueryCallback;
import org.junit.Test;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.handlers.Backups;
import uk.me.mantas.eternity.handlers.BridgeHandler;
import uk.me.mantas.eternity.handlers.BridgeHandler.Lane;
import uk.me.mantas.eternity.handlers.CatalogQuery;
import uk.me.mantas.eternity.handlers.CompareSaves;
import uk.me.mantas.eternity.handlers.ConvertSave;
import uk.me.mantas.eternity.handlers.DeleteSavedGame;
import uk.me.mantas.eternity.handlers.GameData;
import uk.me.mantas.eternity.handlers.GetDefaultSaveLocation;
import uk.me.mantas.eternity.handlers.GetGameStructures;
import uk.me.mantas.eternity.handlers.GetIdentityEffects;
import uk.me.mantas.eternity.handlers.GetLanguages;
import uk.me.mantas.eternity.handlers.GetVendors;
import uk.me.mantas.eternity.handlers.OpenSavedGame;
import uk.me.mantas.eternity.handlers.RenameSavedGame;
import uk.me.mantas.eternity.handlers.SaveChanges;
import uk.me.mantas.eternity.handlers.SaveSettings;
import uk.me.mantas.eternity.tests.TestHarness;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Verifies {@link BridgeHandler}'s guaranteed-answer contract and every
 * handler's execution lane ({@link Lane#WORKER} vs {@link Lane#MUTATION}).
 */
public class BridgeHandlerTest extends TestHarness {
	@Test
	public void dispatchesToDeclaredLane () {
		final Environment mockEnv = mockEnvironment();
		final ExecutorService workers = mock(ExecutorService.class);
		final ExecutorService mutation = mock(ExecutorService.class);
		when(mockEnv.workers()).thenReturn(workers);
		when(mockEnv.mutationWorker()).thenReturn(mutation);

		final BridgeHandler workerHandler = new BridgeHandler(Lane.WORKER) {
			@Override
			protected void handle (final String request, final CefQueryCallback callback) {
				callback.success("ok");
			}
		};
		final BridgeHandler mutationHandler = new BridgeHandler(Lane.MUTATION) {
			@Override
			protected void handle (final String request, final CefQueryCallback callback) {
				callback.success("ok");
			}
		};

		workerHandler.onQuery(mock(CefBrowser.class), 1, "{}", false, mock(CefQueryCallback.class));
		verify(workers).execute(any(Runnable.class));
		verify(mutation, never()).execute(any(Runnable.class));

		mutationHandler.onQuery(mock(CefBrowser.class), 2, "{}", false, mock(CefQueryCallback.class));
		verify(mutation).execute(any(Runnable.class));
	}

	@Test
	public void handlerThatReturnsWithoutAnsweringStillFailsQuery () {
		final BridgeHandler silent = new BridgeHandler(Lane.WORKER) {
			@Override
			protected void handle (final String request, final CefQueryCallback callback) {
				// Buggy branch: returns without calling success() or failure().
			}
		};

		final CefQueryCallback callback = mock(CefQueryCallback.class);
		silent.onQuery(mock(CefBrowser.class), 1, "{}", false, callback);

		verify(callback, timeout(5000)).failure(eq(-1), contains("without producing a response"));
		verify(callback, never()).success(anyString());
	}

	@Test
	public void answeringThenThrowingDoesNotDoubleAnswer () {
		final BridgeHandler noisy = new BridgeHandler(Lane.WORKER) {
			@Override
			protected void handle (final String request, final CefQueryCallback callback) {
				callback.success("first");
				callback.success("second");
				throw new IllegalStateException("after answer");
			}
		};

		final CefQueryCallback callback = mock(CefQueryCallback.class);
		noisy.onQuery(mock(CefBrowser.class), 1, "{}", false, callback);

		verify(callback, timeout(5000)).success("first");
		Environment.joinAllWorkers();
		verify(callback, never()).failure(anyInt(), anyString());
		verifyNoMoreInteractions(callback);
	}

	@Test
	public void handlersUseTheirProperExecutionLanesAndDoNotAbuseCatalogQuery () {
		// Working-save and saves-folder mutators / readers must serialize on MUTATION.
		assertEquals(Lane.MUTATION, new OpenSavedGame().lane());
		assertEquals(Lane.MUTATION, new GetVendors().lane());
		assertEquals(Lane.MUTATION, new DeleteSavedGame().lane());
		assertEquals(Lane.MUTATION, new Backups().lane());
		assertEquals(Lane.MUTATION, new RenameSavedGame().lane());
		assertEquals(Lane.MUTATION, new ConvertSave().lane());
		assertEquals(Lane.MUTATION, new SaveChanges().lane());

		// Blocking read/settings queries must run off the CEF IPC thread on WORKER.
		assertEquals(Lane.WORKER, new CompareSaves().lane());
		assertEquals(Lane.WORKER, new GameData().lane());
		assertEquals(Lane.WORKER, new GetDefaultSaveLocation().lane());
		assertEquals(Lane.WORKER, new SaveSettings().lane());
		assertEquals(Lane.WORKER, new GetIdentityEffects().lane());
		assertEquals(Lane.WORKER, new GetLanguages().lane());
		assertEquals(Lane.WORKER, new GetGameStructures().lane());

		// CompareSaves and GetVendors are not catalog browsers.
		assertFalse(CatalogQuery.class.isAssignableFrom(CompareSaves.class));
		assertFalse(CatalogQuery.class.isAssignableFrom(GetVendors.class));
	}

	@Test
	public void openSavedGameSerializesBehindPriorMutationWork () throws Exception {
		final CountDownLatch started = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		final AtomicBoolean mutationDone = new AtomicBoolean(false);
		final AtomicBoolean openSawMutationDone = new AtomicBoolean(false);
		final CountDownLatch openAnswered = new CountDownLatch(1);

		Environment.getInstance().mutationWorker().execute(() -> {
			started.countDown();
			try {
				release.await(5, TimeUnit.SECONDS);
			} catch (final InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
			mutationDone.set(true);
		});

		assertTrue(started.await(5, TimeUnit.SECONDS));

		final CefQueryCallback callback = new CefQueryCallback() {
			@Override
			public void success (final String response) {
				openSawMutationDone.set(mutationDone.get());
				openAnswered.countDown();
			}

			@Override
			public void failure (final int code, final String message) {
				openAnswered.countDown();
			}
		};

		new OpenSavedGame().onQuery(mock(CefBrowser.class), 0, "Z:\\does-not-exist-save", false, callback);
		assertFalse("OpenSavedGame must wait for prior mutationWorker work"
			, openAnswered.await(150, TimeUnit.MILLISECONDS));

		release.countDown();
		assertTrue(openAnswered.await(5, TimeUnit.SECONDS));
		assertTrue("OpenSavedGame ran only after prior mutation finished", openSawMutationDone.get());
	}
}
