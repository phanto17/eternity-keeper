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

package uk.me.mantas.eternity.tests.environment;

import org.junit.Test;
import uk.me.mantas.eternity.environment.WindowsRegistry;
import uk.me.mantas.eternity.tests.TestHarness;

import java.util.List;

import static org.junit.Assert.*;

public class WindowsRegistryTest extends TestHarness {
	@Test
	public void capturesOutputOfFastCommand () {
		final boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		final String[] cmd = windows
			? new String[]{"cmd.exe", "/c", "echo", "hello-reg"}
			: new String[]{"/bin/sh", "-c", "echo hello-reg"};

		final List<String> lines = WindowsRegistry.runWithTimeout(5000L, cmd);
		assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.contains("hello-reg")));
	}

	@Test
	public void returnsEmptyListWhenProcessExceedsTimeout () {
		final boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		final String[] cmd = windows
			? new String[]{"ping", "-n", "10", "127.0.0.1"}
			: new String[]{"/bin/sh", "-c", "sleep 10"};

		final long start = System.currentTimeMillis();
		final List<String> lines = WindowsRegistry.runWithTimeout(300L, cmd);
		final long elapsed = System.currentTimeMillis() - start;

		assertTrue("timed out command returns empty list", lines.isEmpty());
		assertTrue("returned well before process natural exit (" + elapsed + "ms)", elapsed < 5000L);
	}

	@Test
	public void missingExecutableReturnsEmptyList () {
		assertTrue(WindowsRegistry.runWithTimeout(1000L, "definitely-not-a-real-binary-xyz").isEmpty());
	}
}
