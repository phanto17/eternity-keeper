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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * Enforces acyclic Clean Architecture package boundaries and keeps JCEF
 * ({@code org.cef.*}) out of core domain, environment, and serializer layers.
 */
public class ArchitectureBoundariesTest extends TestHarness {
	private static final Path MAIN_ROOT =
		new File("src/main/java/uk/me/mantas/eternity").toPath();

	private static final Pattern IMPORT_LINE =
		Pattern.compile("^\\s*import\\s+(?:static\\s+)?([\\w.]+)\\s*;");

	private static List<String> violations (
		final String subpackage, final String... forbiddenPrefixes) throws IOException {

		final Path dir = MAIN_ROOT.resolve(subpackage);
		assertTrue("expected package directory: " + dir, Files.isDirectory(dir));

		final List<String> found = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(dir)) {
			final List<Path> files = new ArrayList<>();
			walk.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
			assertFalse("expected Java files in " + subpackage, files.isEmpty());

			for (final Path file : files) {
				final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
				for (int i = 0; i < lines.size(); i++) {
					final Matcher m = IMPORT_LINE.matcher(lines.get(i));
					if (!m.find()) {
						continue;
					}

					final String imported = m.group(1);
					for (final String forbidden : forbiddenPrefixes) {
						if (imported.startsWith(forbidden)) {
							found.add(MAIN_ROOT.relativize(file) + ":" + (i + 1) + " -> " + imported);
						}
					}
				}
			}
		}

		return found;
	}

	@Test
	public void ioIsAZeroDependencyLeaf () throws IOException {
		final List<String> bad = violations("io"
			, "uk.me.mantas.eternity."
			, "org.cef.");
		assertTrue("io/ boundary violations:\n" + String.join("\n", bad), bad.isEmpty());
	}

	@Test
	public void serializerDependsOnNoOuterLayerOrCef () throws IOException {
		final List<String> bad = violations("serializer"
			, "uk.me.mantas.eternity.environment."
			, "uk.me.mantas.eternity.factory."
			, "uk.me.mantas.eternity.save."
			, "uk.me.mantas.eternity.handlers."
			, "org.cef."
			, "java.lang.reflect.");
		assertTrue("serializer/ boundary violations:\n" + String.join("\n", bad), bad.isEmpty());
	}

	@Test
	public void gamePackageContainsOnlyLeanDomainEnumsAndVector3 () {
		final File gameDir = MAIN_ROOT.resolve("game").toFile();
		final String[] files = gameDir.list((dir, name) -> name.endsWith(".java"));
		assertNotNull(files);
		assertTrue("Expected <= 12 lean domain files in game/, found " + files.length + ": "
			+ Arrays.toString(files), files.length <= 12);
		assertFalse("TypeMap.java should be retired",
			MAIN_ROOT.resolve("serializer/TypeMap.java").toFile().exists());
		assertFalse("ClassFinder.java should be retired",
			MAIN_ROOT.resolve("environment/ClassFinder.java").toFile().exists());
	}

	@Test
	public void environmentDoesNotImportSaveHandlersOrCef () throws IOException {
		final List<String> bad = violations("environment"
			, "uk.me.mantas.eternity.save."
			, "uk.me.mantas.eternity.handlers."
			, "uk.me.mantas.eternity.factory."
			, "org.cef.");
		assertTrue("environment/ boundary violations:\n" + String.join("\n", bad), bad.isEmpty());
	}

	@Test
	public void saveDoesNotImportHandlersFactoryOrCef () throws IOException {
		final List<String> bad = violations("save"
			, "uk.me.mantas.eternity.handlers."
			, "uk.me.mantas.eternity.factory."
			, "org.cef.");
		assertTrue("save/ boundary violations:\n" + String.join("\n", bad), bad.isEmpty());
	}

	@Test
	public void factoryPackageIsRetired () {
		final File factoryDir = MAIN_ROOT.resolve("factory").toFile();
		final String[] remaining = factoryDir.isDirectory() ? factoryDir.list() : null;
		assertTrue("factory/ should be retired, found: " + Arrays.toString(remaining)
			, remaining == null || remaining.length == 0);
	}

	@Test
	public void noProductionJavaFileExceedsLineCeiling () throws IOException {
		final int maxLines = 700;
		final List<String> oversized = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(MAIN_ROOT)) {
			final List<Path> files = new ArrayList<>();
			walk.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
			assertFalse("expected Java files under " + MAIN_ROOT, files.isEmpty());

			for (final Path file : files) {
				final int lineCount = Files.readAllLines(file, StandardCharsets.UTF_8).size();
				if (lineCount > maxLines) {
					oversized.add(MAIN_ROOT.relativize(file) + " (" + lineCount + " lines > " + maxLines + ")");
				}
			}
		}

		assertTrue("Decompose oversized production files:\n" + String.join("\n", oversized)
			, oversized.isEmpty());
	}
}
