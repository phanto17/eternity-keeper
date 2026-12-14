/**
 * Eternity Keeper, a Pillars of Eternity save game editor.
 * Copyright (C) 2016 the authors.
 * <p>
 * Eternity Keeper is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * <p>
 * Eternity Keeper is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package uk.me.mantas.eternity;

import org.apache.commons.io.FileUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TestEnvironment {
	private static final int DEFAULT_NUM_SAVES = 3;
	private static final String DEFAULT_WORKSPACE = "EK_TEST_ENV";

	private static final String USAGE =
		"Usage: TestEnvironment <game location> <save location> [-n|--num-saves N] [-w|--workspace NAME]";

	/** Parsed CLI options for {@link TestEnvironment}. */
	public static final class Options {
		public final File gameLocation;
		public final File saveLocation;
		public final int numSaves;
		public final String workspace;
		public final boolean help;

		Options (
			final File gameLocation
			, final File saveLocation
			, final int numSaves
			, final String workspace
			, final boolean help) {

			this.gameLocation = gameLocation;
			this.saveLocation = saveLocation;
			this.numSaves = numSaves;
			this.workspace = workspace;
			this.help = help;
		}
	}

	public static Options parseArgs (final String[] args) {
		final List<String> positional = new ArrayList<>();
		int numSaves = DEFAULT_NUM_SAVES;
		String workspace = DEFAULT_WORKSPACE;

		for (int i = 0; i < args.length; i++) {
			final String arg = args[i];
			if ("-h".equals(arg) || "--help".equals(arg)) {
				return new Options(null, null, numSaves, workspace, true);
			} else if ("-n".equals(arg) || "--num-saves".equals(arg)) {
				if (i + 1 >= args.length) {
					throw new IllegalArgumentException("Missing value for " + arg + ".\n" + USAGE);
				}

				try {
					numSaves = Integer.parseInt(args[++i]);
				} catch (final NumberFormatException e) {
					throw new IllegalArgumentException("Invalid integer for " + arg + ": " + args[i]);
				}

				if (numSaves < 1) {
					throw new IllegalArgumentException(arg + " must be at least 1.");
				}
			} else if ("-w".equals(arg) || "--workspace".equals(arg)) {
				if (i + 1 >= args.length) {
					throw new IllegalArgumentException("Missing value for " + arg + ".\n" + USAGE);
				}

				workspace = args[++i];
			} else if (arg.startsWith("-")) {
				throw new IllegalArgumentException("Unknown option: " + arg + "\n" + USAGE);
			} else {
				positional.add(arg);
			}
		}

		if (positional.size() != 2) {
			throw new IllegalArgumentException(
				"Expected <game location> and <save location>.\n" + USAGE);
		}

		return new Options(
			new File(positional.get(0)), new File(positional.get(1)), numSaves, workspace, false);
	}

	public static void main (final String[] args) {
		try {
			final Options options = parseArgs(args);
			if (options.help) {
				System.out.println(USAGE);
				return;
			}

			new TestEnvironment(options);
		} catch (final IllegalArgumentException e) {
			System.err.printf("%s%n", e.getMessage());
			System.exit(1);
		}
	}

	public TestEnvironment (final Options options) {
		final File gameLocation = options.gameLocation;
		final File saveLocation = options.saveLocation;
		final int numSaves = options.numSaves;
		final String workspacePrefix = options.workspace;

		final File workspace = new File(System.getProperty("java.io.tmpdir"), workspacePrefix);

		if (workspace.exists()) {
			try {
				System.out.printf("Deleting old workspace...%n");
				FileUtils.deleteDirectory(workspace);
			} catch (final IOException e) {
				System.err.printf(
					"Unable to clean old workspace directory '%s': %s%n"
					, workspace.getAbsolutePath()
					, e.getMessage());
				System.exit(1);
			}
		}

		final File gameWorkspace = new File(workspace, "poe");
		final File saveWorkspace = new File(workspace, "save");

		final File portraitsLocation =
			gameLocation.toPath()
				.resolve("PillarsOfEternity_Data")
				.resolve("data")
				.resolve("art")
				.resolve("gui")
				.resolve("portraits")
				.toFile();

		final File portraitsWorkspace =
			gameWorkspace.toPath()
				.resolve("PillarsOfEternity_Data")
				.resolve("data")
				.resolve("art")
				.resolve("gui")
				.resolve("portraits")
				.toFile();

		if (!workspace.mkdirs() || !saveWorkspace.mkdir() || !portraitsWorkspace.mkdirs()) {
			System.err.printf(
				"Unable to create workspace directory '%s'.%n"
				, workspace.getAbsolutePath());
			System.exit(1);
		}

		// The game's own words, in every language it ships: hireling and
		// prisoner names are only ids into these tables (save/GameText), quests
		// are named out of them, and the catalogs' names are shown in the
		// language of the game through them. Not the conversations, which are
		// three quarters of the text and which nothing reads.
		final Path localized = Paths.get("PillarsOfEternity_Data", "data", "localized");

		try {
			System.out.printf("Copying portraits...%n");
			FileUtils.copyDirectory(portraitsLocation, portraitsWorkspace);

			System.out.printf("Copying the game's text...%n");
			final File[] languages = gameLocation.toPath().resolve(localized).toFile()
				.listFiles(File::isDirectory);

			for (final File language : languages == null ? new File[0] : languages) {
				final File copy =
					gameWorkspace.toPath().resolve(localized).resolve(language.getName()).toFile();

				final File description = new File(language, "language.xml");
				if (description.isFile()) {
					FileUtils.copyFileToDirectory(description, copy);
				}

				for (final String part : new String[]{"game", "quests"}) {
					final File tables = new File(new File(language, "text"), part);
					if (tables.isDirectory()) {
						FileUtils.copyDirectory(tables, new File(new File(copy, "text"), part));
					}
				}
			}
		} catch (final IOException e) {
			System.err.printf("Failed: %s%n", e.getMessage());
			System.exit(1);
		}

		System.out.printf("Copying saves...%n");

		final File[] saveGames = saveLocation.listFiles((dir, name) -> name.endsWith(".savegame"));
		if (saveGames != null) {
			Arrays.stream(saveGames).limit(numSaves).forEach(f -> {
				try {
					FileUtils.copyFileToDirectory(f, saveWorkspace);
				} catch (final IOException e) {
					System.err.printf(
						"Unable to copy '%s' to '%s': %s%n"
						, f.getAbsolutePath()
						, saveWorkspace.getAbsolutePath()
						, e.getMessage());
				}
			});
		}

		final Settings settings = Settings.getInstance();
		settings.json.put("gameLocation", gameWorkspace.getAbsolutePath());
		settings.json.put("savesLocation", saveWorkspace.getAbsolutePath());
		settings.save();
	}
}
