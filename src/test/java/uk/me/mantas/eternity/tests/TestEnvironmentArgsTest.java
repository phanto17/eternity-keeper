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

package uk.me.mantas.eternity.tests;

import org.junit.Test;
import uk.me.mantas.eternity.TestEnvironment;

import java.io.File;

import static org.junit.Assert.*;

public class TestEnvironmentArgsTest extends TestHarness {
	@Test
	public void parsesRequiredArgsWithDefaults () {
		final TestEnvironment.Options opts =
			TestEnvironment.parseArgs(new String[]{"D:/poe", "C:/saves"});

		assertEquals(new File("D:/poe"), opts.gameLocation);
		assertEquals(new File("C:/saves"), opts.saveLocation);
		assertEquals(3, opts.numSaves);
		assertEquals("EK_TEST_ENV", opts.workspace);
		assertFalse(opts.help);
	}

	@Test
	public void parsesShortAndLongFlags () {
		final TestEnvironment.Options opts = TestEnvironment.parseArgs(new String[]{
			"D:/poe", "C:/saves", "-n", "12", "--workspace", "MY_ENV"});

		assertEquals(12, opts.numSaves);
		assertEquals("MY_ENV", opts.workspace);
	}

	@Test
	public void rejectsInvalidCountAndMissingArgs () {
		try {
			TestEnvironment.parseArgs(new String[]{"D:/poe"});
			fail("expected IllegalArgumentException for missing save location");
		} catch (final IllegalArgumentException expected) {
			// expected
		}

		try {
			TestEnvironment.parseArgs(new String[]{"D:/poe", "C:/saves", "-n", "0"});
			fail("expected IllegalArgumentException for numSaves < 1");
		} catch (final IllegalArgumentException expected) {
			// expected
		}
	}

	@Test
	public void helpFlagSetsHelp () {
		assertTrue(TestEnvironment.parseArgs(new String[]{"--help"}).help);
		assertTrue(TestEnvironment.parseArgs(new String[]{"-h"}).help);
	}
}
