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

package uk.me.mantas.eternity.tests.io;

import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.io.AtomicFiles;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class AtomicFilesTest extends TestHarness {
	@Test
	public void moveReplaceCreatesNewTarget () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File source = new File(dir, "source.tmp");
		final File target = new File(dir, "target.dat");
		Files.write(source.toPath(), "hello".getBytes(StandardCharsets.UTF_8));

		AtomicFiles.moveReplace(source, target);

		assertFalse(source.exists());
		assertTrue(target.isFile());
		assertEquals("hello", new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
	}

	@Test
	public void moveReplaceOverwritesExistingTarget () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File source = new File(dir, "source.tmp");
		final File target = new File(dir, "target.dat");
		Files.write(target.toPath(), "old".getBytes(StandardCharsets.UTF_8));
		Files.write(source.toPath(), "new".getBytes(StandardCharsets.UTF_8));

		AtomicFiles.moveReplace(source, target);

		assertFalse(source.exists());
		assertEquals("new", new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
	}

	@Test
	public void siblingTempLivesNextToTargetAndIsUnique () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File target = new File(dir, "settings.json");

		final File a = AtomicFiles.siblingTemp(target, ".saving");
		final File b = AtomicFiles.siblingTemp(target, ".saving");

		assertEquals(dir.getCanonicalFile(), a.getParentFile().getCanonicalFile());
		assertTrue(a.getName().startsWith("settings.json."));
		assertTrue(a.getName().endsWith(".saving"));
		assertFalse(a.exists());
		assertNotEquals(a.getName(), b.getName());
	}
}
