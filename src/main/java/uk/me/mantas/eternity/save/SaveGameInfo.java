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


package uk.me.mantas.eternity.save;

import org.apache.commons.io.FileUtils;
import uk.me.mantas.eternity.Logger;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

public class SaveGameInfo {
	private static final Logger logger = Logger.getLogger(SaveGameInfo.class);
	private static final DateTimeFormatter DATE_FORMATTER =
		DateTimeFormatter.ofPattern("M/d/yyyy H:m:s", Locale.ROOT);

	public static final String[] REQUIRED_FILES = {
		"0.png"
		, "screenshot.png"
		, "saveinfo.xml"
	};

	public static final String[] OPTIONAL_FILES = {
		"1.png"
		, "2.png"
		, "3.png"
		, "4.png"
		, "5.png"
	};

	public String guid;
	public String systemName;
	public String absolutePath;
	public String playerName;
	public String sceneTitle;
	public int chapter;
	public boolean trialOfIron;
	public Instant timestamp;
	public String userSaveName;
	public String difficulty;

	public String screenshot;
	public List<String> portraits = new ArrayList<>();

	public SaveGameInfo (File saveFolder, Map<String, File> infoFiles)
		throws SaveFileInfoException {

		absolutePath = saveFolder.getAbsolutePath();

		try {
			extractGUIDAndSystemName(saveFolder);
		} catch (ArrayIndexOutOfBoundsException e) {
			logger.error(
				"Save folder name was malformed: %s%n"
				, saveFolder.getName());

			throw new SaveFileInfoException(
				"its file name is not one the game gives a save"
					+ " (a session, a number and an area, with spaces between)");
		}

		if (!parseSaveInfoXML(infoFiles.get("saveinfo.xml"))) {
			throw new SaveFileInfoException("its saveinfo.xml could not be read");
		}

		if (!encodeImageData(infoFiles)) {
			throw new SaveFileInfoException("its screenshot or a portrait could not be read");
		}
	}

	private void extractGUIDAndSystemName (File saveFolder)
		throws ArrayIndexOutOfBoundsException {

		String[] nameComponents =
			saveFolder.getName().replace(".savegame", "").split(" ");

		guid = nameComponents[0];
		systemName = nameComponents[1];

		if (nameComponents.length > 2) {
			systemName =
				Arrays.stream(nameComponents, 2, nameComponents.length)
					.collect(Collectors.joining(" "));
		}
	}

	private boolean encodeImageData (Map<String, File> infoFiles) {
		try {
			byte[] screenshotData =
				FileUtils.readFileToByteArray(infoFiles.get("screenshot.png"));

			screenshot = Base64.getEncoder().encodeToString(screenshotData);

			for (int i = 0; i < 6; i++) {
				File imageFile = infoFiles.get(String.format("%d.png", i));
				if (imageFile == null) {
					break;
				}

				byte[] imageData = FileUtils.readFileToByteArray(imageFile);
				portraits.add(Base64.getEncoder().encodeToString(imageData));
			}

			return screenshot.length() > 0 && portraits.size() > 0;
		} catch (IOException e) {
			logger.error(
				"Error reading image files: %s%n"
				, e.getMessage());
		}

		return false;
	}

	private boolean parseSaveInfoXML (File saveInfoXML) {
		try {
			final Map<String, String> fields = SaveInfoXml.read(saveInfoXML);
			playerName = fields.get("PlayerName");
			sceneTitle = fields.get("SceneTitle");
			difficulty = fields.get("Difficulty");
			userSaveName = fields.get("UserSaveName");
			chapter = Integer.parseInt(requireField(fields, "Chapter").trim());
			trialOfIron = parseStrictBoolean(requireField(fields, "TrialOfIron").trim());
			final String timestampText = requireField(fields, "RealTimestamp").trim();
			timestamp = LocalDateTime.parse(timestampText, DATE_FORMATTER).toInstant(ZoneOffset.UTC);
			return true;
		} catch (RuntimeException e) {
			// Text that is not XML, a field that is missing, a date that is not
			// one: whatever is wrong with one save's summary costs that save
			// its tile and nothing else.
			logger.error(
				"Error parsing %s: %s%n"
				, saveInfoXML == null ? "saveinfo.xml" : saveInfoXML.getAbsolutePath()
				, e.toString());
		} catch (IOException e) {
			logger.error(
				"Error reading %s: %s%n"
				, saveInfoXML == null ? "saveinfo.xml" : saveInfoXML.getAbsolutePath()
				, e.getMessage());
		}

		return false;
	}

	private static String requireField (final Map<String, String> fields, final String key) {
		final String value = fields.get(key);
		if (value == null) {
			throw new IllegalArgumentException("Missing required field: " + key);
		}

		return value;
	}

	private static boolean parseStrictBoolean (final String value) {
		if ("true".equalsIgnoreCase(value)) {
			return true;
		}

		if ("false".equalsIgnoreCase(value)) {
			return false;
		}

		throw new IllegalArgumentException("Invalid boolean value: " + value);
	}

	/** Why a save has no tile, in words that finish "… is not listed, because". */
	public static class SaveFileInfoException extends Exception {
		SaveFileInfoException (final String reason) {
			super(reason);
		}
	}

	static void updateSaveInfo (File saveDirectory, String newUserSaveName)
		throws IOException {

		updateSaveInfo(saveDirectory, newUserSaveName, Collections.emptyMap());
	}

	/**
	 * Rewrites saveinfo.xml — the display name, plus any other fields the edit
	 * touched.
	 */
	static void updateSaveInfo (
		File saveDirectory, String newUserSaveName, Map<String, String> extraFields)
		throws IOException {

		SaveInfoXml.update(new File(saveDirectory, "saveinfo.xml"), newUserSaveName, extraFields);
	}
}
