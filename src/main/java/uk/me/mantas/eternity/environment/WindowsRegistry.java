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

package uk.me.mantas.eternity.environment;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Bounded-timeout helper for querying the Windows registry via {@code reg.exe}.
 *
 * <p>Used by {@link GameLocator} and {@link GameLanguage} so neither spawns an
 * unbounded subprocess or duplicates process-draining boilerplate. On
 * non-Windows hosts or on timeout/error, returns an empty list.
 */
public final class WindowsRegistry {
	private static final long DEFAULT_TIMEOUT_MS = 5000L;

	private WindowsRegistry () {}

	/** Runs {@code reg query <args...>} with a bounded timeout and returns its output lines. */
	public static List<String> query (final String... args) {
		final String[] command = new String[args.length + 2];
		command[0] = "reg";
		command[1] = "query";
		System.arraycopy(args, 0, command, 2, args.length);
		return runWithTimeout(DEFAULT_TIMEOUT_MS, command);
	}

	/**
	 * Executes {@code command}, draining its merged output on a daemon reader
	 * thread so a hung child process cannot deadlock past {@code timeoutMs}.
	 */
	public static List<String> runWithTimeout (final long timeoutMs, final String... command) {
		final Process process;
		try {
			process = new ProcessBuilder(command)
				.redirectErrorStream(true)
				.start();
		} catch (final IOException e) {
			// No reg command at all: not Windows, and not an error here.
			return Collections.emptyList();
		}

		final List<String> output = new ArrayList<>();
		final Thread drainer = new Thread(() -> {
			try (final BufferedReader reader = new BufferedReader(
				new InputStreamReader(process.getInputStream()))) {

				String line;
				while ((line = reader.readLine()) != null) {
					output.add(line);
				}
			} catch (final IOException ignored) {
				// Process closed or forcibly killed on timeout.
			}
		}, "ek-reg-reader");
		drainer.setDaemon(true);
		drainer.start();

		try {
			final boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
			if (!finished) {
				process.destroyForcibly();
				drainer.join(500L);
				return Collections.emptyList();
			}

			drainer.join(1000L);
		} catch (final InterruptedException e) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			return Collections.emptyList();
		}

		return output;
	}
}
