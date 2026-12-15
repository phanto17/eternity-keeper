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

package uk.me.mantas.eternity.save;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import org.apache.commons.io.FileUtils;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.environment.UnpackedSaves;
import uk.me.mantas.eternity.io.AtomicFiles;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Headless application service for listing, staging, cloning, naming, and
 * packaging save archives. Browser handlers adapt its typed results to the
 * bridge protocol; this class has no JCEF or JSON dependency.
 */
public final class SaveArchiveService {
	private static final Logger logger = Logger.getLogger(SaveArchiveService.class);
	public enum Failure {
		INVALID_ARCHIVE,
		MISSING_METADATA
	}

	/** A user-actionable archive failure with its underlying extraction reason. */
	public static final class SaveArchiveException extends Exception {
		private final Failure failure;

		SaveArchiveException (final Failure failure, final String message) {
			super(message);
			this.failure = failure;
		}

		public Failure failure () {
			return failure;
		}
	}

	/** Immutable result of a directory scan. */
	public static final class SaveListResult {
		private final List<SaveGameInfo> saves;
		private final List<SaveGameExtractor.Unreadable> unreadable;
		private final boolean directoryFound;

		SaveListResult (
			final List<SaveGameInfo> saves
			, final List<SaveGameExtractor.Unreadable> unreadable
			, final boolean directoryFound) {

			this.saves = Collections.unmodifiableList(new ArrayList<>(saves));
			this.unreadable = Collections.unmodifiableList(new ArrayList<>(unreadable));
			this.directoryFound = directoryFound;
		}

		public List<SaveGameInfo> saves () { return saves; }
		public List<SaveGameExtractor.Unreadable> unreadable () { return unreadable; }
		public boolean directoryFound () { return directoryFound; }
	}

	private final File workingDirectory;
	private final UnpackedSaves unpacked;
	private volatile SaveGameExtractor extractor;

	public SaveArchiveService (final File workingDirectory, final UnpackedSaves unpacked) {
		this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory");
		this.unpacked = Objects.requireNonNull(unpacked, "unpacked");
	}

	/** Scans a save folder and returns its parsed tiles without involving the UI. */
	public SaveListResult list (final File savesDirectory) throws IOException {
		return list(savesDirectory, extractor -> {});
	}

	/** Scans a folder and publishes progress metadata before extraction begins. */
	public SaveListResult list (
		final File savesDirectory, final Consumer<SaveGameExtractor> progressSource) throws IOException {

		if (!workingDirectory.exists() && !workingDirectory.mkdirs()) {
			throw new IOException("Unable to create save staging directory: "
				+ workingDirectory.getAbsolutePath());
		}
		FileUtils.cleanDirectory(workingDirectory);
		unpacked.forgetAll();
		extractor = new SaveGameExtractor(
			savesDirectory == null ? "" : savesDirectory.getAbsolutePath()
			, workingDirectory, unpacked);
		progressSource.accept(extractor);
		final Optional<SaveGameInfo[]> found = extractor.unpackAllSaves();
		final List<SaveGameInfo> saves = new ArrayList<>();
		if (found.isPresent()) {
			Collections.addAll(saves, found.get());
		}
		return new SaveListResult(saves, extractor.unreadable()
			, savesDirectory != null && savesDirectory.isDirectory());
	}

	/** Extracts a dropped archive's tile into an isolated staging directory. */
	public SaveGameInfo stageArchive (final File archive) throws SaveArchiveException {
		if (archive == null || !archive.isFile()
			|| !archive.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".savegame")) {
			throw new SaveArchiveException(Failure.INVALID_ARCHIVE,
				"Choose a Pillars of Eternity .savegame archive.");
		}

		final File parent = archive.getParentFile();
		extractor = new SaveGameExtractor(parent == null ? "" : parent.getAbsolutePath()
			, workingDirectory, unpacked);
		final Optional<SaveGameInfo> result = extractor.unpackSingleSave(archive);
		if (result.isPresent()) {
			return result.get();
		}

		final List<SaveGameExtractor.Unreadable> unreadable = extractor.unreadable();
		final String reason = unreadable.isEmpty()
			? "The archive could not be unpacked."
			: unreadable.get(0).reason;
		final Failure failure = reason.contains("saveinfo.xml") || reason.contains("file name")
			? Failure.MISSING_METADATA : Failure.INVALID_ARCHIVE;
		throw new SaveArchiveException(failure, reason);
	}

	/** Completes lazy extraction before any opener or editor reads the folder. */
	public void complete (final File folder) throws IOException {
		unpacked.complete(folder);
	}

	/** Progress source used by the CEF adapter while a list operation runs. */
	public SaveGameExtractor extractor () {
		return extractor;
	}

	/**
	 * Packages {@code saveDirectory} into a {@code .savegame} archive inside
	 * {@code savesDirectory} via a sibling {@code .saving} temp file, backing up
	 * any existing archive before replacing it atomically (invariants 1 &amp; 16).
	 */
	public static void packageSaveGame (final File saveDirectory, final File savesDirectory)
		throws IOException {

		if (savesDirectory == null || savesDirectory.getPath().isEmpty()) {
			logger.error("Saves location is not set in settings!%n");
			throw new IOException("Pillars of Eternity saves location is not set in settings.");
		}

		logger.info("Target saves directory: %s (exists: %b, dir: %b)%n",
			savesDirectory.getAbsolutePath(), savesDirectory.exists(),
			savesDirectory.isDirectory());

		if (!savesDirectory.exists()) {
			throw new IOException(
				"Pillars of Eternity saves directory does not exist: "
					+ savesDirectory.getAbsolutePath());
		}

		final File saveFile = new File(savesDirectory, saveDirectory.getName());
		final File[] saveContents = saveDirectory.listFiles();
		if (saveContents == null || saveContents.length == 0) {
			logger.error("Save directory is empty or inaccessible: %s%n", saveDirectory.getAbsolutePath());
			throw new IOException("No files found to package in " + saveDirectory.getAbsolutePath());
		}

		final File saving = AtomicFiles.siblingTemp(saveFile, ".saving");
		logger.info("Zipping %d files into %s%n", saveContents.length, saving.getAbsolutePath());

		try {
			try (final ZipFile saveArchive = new ZipFile(saving)) {
				saveArchive.addFiles(
					new ArrayList<>(Arrays.asList(saveContents)), new ZipParameters());
			}

			if (!saving.isFile() || saving.length() < 1) {
				throw new IOException("Nothing was written for " + saveFile.getName());
			}

			if (saveFile.exists()) {
				// Copy into backups before overwriting; failure stops the Save.
				SaveBackups.forThisProcess().backup(saveFile, SaveBackups.Reason.OVERWRITE);
			}

			AtomicFiles.moveReplace(saving, saveFile);
			logger.info("Successfully packaged save game: %s%n", saveFile.getAbsolutePath());
		} finally {
			if (saving.exists() && !saving.delete()) {
				saving.deleteOnExit();
			}
		}
	}

	/**
	 * Clones an unpacked save directory to a fresh numbered directory in
	 * {@code workingDirectory} that collides with nothing in either
	 * {@code workingDirectory} or {@code savesDirectory} (invariants 1 &amp; 24).
	 */
	public static File cloneExtractedSave (
		final File sourceDirectory, final File workingDirectory, final File savesDirectory)
		throws IOException {

		if (!sourceDirectory.exists() || !sourceDirectory.isDirectory()) {
			logger.error("Source save directory not found or invalid: %s%n",
				sourceDirectory.getAbsolutePath());
			throw new IOException("Source save directory not found: " + sourceDirectory.getAbsolutePath());
		}

		final File newDirectory = createNewSaveDirectory(
			workingDirectory, savesDirectory, sourceDirectory.getAbsolutePath());

		logger.info("Cloning save from '%s' to '%s'%n",
			sourceDirectory.getAbsolutePath(), newDirectory.getAbsolutePath());

		final File[] sourceFiles = sourceDirectory.listFiles();
		if (sourceFiles != null) {
			logger.info("Source directory contains %d files.%n", sourceFiles.length);
		} else {
			logger.warn("Source directory listFiles() returned null!%n");
		}

		try {
			FileUtils.copyDirectory(sourceDirectory, newDirectory);
		} catch (final IOException e) {
			// Don't leave a partial clone behind occupying a sequence number.
			FileUtils.deleteQuietly(newDirectory);
			throw e;
		}

		final File[] targetFiles = newDirectory.listFiles();
		if (targetFiles != null) {
			logger.info("Cloning complete. Target directory contains %d files.%n", targetFiles.length);
		} else {
			logger.error("Target directory is empty after copy!%n");
		}

		return newDirectory;
	}

	/**
	 * The file name a save is about to be written under, computed identically
	 * to {@link #createNewSaveDirectory} without creating anything on disk.
	 */
	public static String previewSaveFileName (
		final String oldSaveAbsolutePath, final File workingDirectory, final File savesDirectory) {

		if (oldSaveAbsolutePath == null || oldSaveAbsolutePath.isEmpty()) {
			return "";
		}

		final String oldSaveName = new File(oldSaveAbsolutePath).getName();
		if (!oldSaveName.contains(" ")) {
			return oldSaveName;
		}

		final String sessionID = oldSaveName.split(" ")[0].replace("-", "");
		final String sceneTitle = sceneTitleOf(oldSaveName);
		final int gameID = getAvailableGameID(workingDirectory, savesDirectory, sessionID);
		return String.format("%s %d %s", sessionID, gameID, sceneTitle);
	}

	static File createNewSaveDirectory (
		final File workingDirectory, final File savesDirectory, final String oldSaveAbsolutePath)
		throws IOException {

		final String oldSaveName = new File(oldSaveAbsolutePath).getName();
		final String sessionID = oldSaveName.split(" ")[0].replace("-", "");
		final int gameID = getAvailableGameID(workingDirectory, savesDirectory, sessionID);
		final String sceneTitle = sceneTitleOf(oldSaveName);
		final File newSaveDirectory = new File(
			workingDirectory, String.format("%s %d %s", sessionID, gameID, sceneTitle));

		if (!newSaveDirectory.exists() && !newSaveDirectory.mkdirs()) {
			throw new IOException("Unable to create directory: " + newSaveDirectory.getAbsolutePath());
		}

		return newSaveDirectory;
	}

	static String sceneTitleOf (final String saveName) {
		final String[] parts = saveName.split(" ", 3);
		return parts.length >= 3 ? parts[2] : saveName.substring(saveName.lastIndexOf(" ") + 1);
	}

	static int getAvailableGameID (
		final File workingDirectory, final File savesDirectory, final String sessionID) {

		// Unique among both the saves unpacked in workingDirectory and the
		// .savegame files sitting in savesDirectory (invariant 24).
		final Set<String> existingIDs = new HashSet<>(
			gameIDs(workingDirectory == null ? null : workingDirectory.listFiles(), sessionID));
		if (savesDirectory != null) {
			existingIDs.addAll(gameIDs(savesDirectory.listFiles(file ->
				file.isFile() && file.getName().toLowerCase().endsWith(".savegame")), sessionID));
		}

		int candidateID = 0;
		while (existingIDs.contains(String.format("%d", candidateID))) {
			candidateID++;
		}

		return candidateID;
	}

	private static Set<String> gameIDs (final File[] saves, final String sessionID) {
		if (saves == null) {
			return Collections.emptySet();
		}

		return Arrays.stream(saves)
			.map(save -> save.getName().split(" "))
			.filter(words -> words.length > 1 && words[0].replace("-", "").equals(sessionID))
			.map(words -> words[1])
			.collect(Collectors.toSet());
	}
}
