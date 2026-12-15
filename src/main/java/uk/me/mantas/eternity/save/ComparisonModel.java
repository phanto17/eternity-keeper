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

import org.json.JSONArray;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.properties.Property;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Input and output data structures shared across {@link SaveComparison} and
 * its section builders: {@link Side}, {@link Section}, {@link Group}, and
 * {@link Row}.
 */
final class ComparisonModel {
	private static final Logger logger = Logger.getLogger(ComparisonModel.class);

	static final String WORLD = "MobileObjects.save";
	static final String INFO = "saveinfo.xml";

	private ComparisonModel () {}

	/** One line: what something was and what it is. */
	static final class Row {
		final String label;
		Object before;
		Object after;
		String format;
		String note;
		/** How far it moved, where the server knows better than the page: the clock. */
		String change;
		String icon;
		/** The item whose icon this row shows, looked up only if it is shown. */
		String item;

		Row (final String label, final Object before, final Object after) {
			this.label = label;
			this.before = before;
			this.after = after;
		}

		Row format (final String format) {
			this.format = format;
			return this;
		}

		Row note (final String note) {
			this.note = note;
			return this;
		}

		JSONObject toJSON () {
			final JSONObject json = new JSONObject().put("label", label);
			if (before != null) {
				json.put("before", before);
			}
			if (after != null) {
				json.put("after", after);
			}
			if (format != null) {
				json.put("format", format);
			}
			if (note != null) {
				json.put("note", note);
			}
			if (change != null) {
				json.put("change", change);
			}
			if (icon != null) {
				json.put("icon", icon);
			}

			return json;
		}
	}

	/** Rows under one heading: a character, a grimoire, the keep. */
	static final class Group {
		final String title;
		String note;
		final List<Row> rows = new ArrayList<>();

		Group (final String title, final String note) {
			this.title = title;
			this.note = note;
		}

		JSONObject toJSON () {
			final JSONArray rowsJson = new JSONArray();
			rows.forEach(row -> rowsJson.put(row.toJSON()));
			final JSONObject json = new JSONObject().put("title", title).put("rows", rowsJson);
			if (note != null) {
				json.put("note", note);
			}

			return json;
		}
	}

	static final class Section {
		final String id;
		final String title;
		final List<Group> groups = new ArrayList<>();

		Section (final String id, final String title) {
			this.id = id;
			this.title = title;
		}

		Group group (final String title, final String note) {
			for (final Group group : groups) {
				if (Objects.equals(group.title, title)) {
					return group;
				}
			}

			final Group group = new Group(title, note);
			groups.add(group);
			return group;
		}

		boolean isEmpty () {
			return groups.stream().allMatch(group -> group.rows.isEmpty() && group.note == null);
		}

		JSONObject toJSON () {
			final JSONArray groupsJson = new JSONArray();
			groups.stream()
				.filter(group -> !group.rows.isEmpty() || group.note != null)
				.forEach(group -> groupsJson.put(group.toJSON()));

			return new JSONObject().put("id", id).put("title", title).put("groups", groupsJson);
		}
	}

	/** One save: its world state, as much as could be read, and saveinfo.xml. */
	static final class Side {
		final File directory;
		final List<Property> packets;
		final SaveModel model;
		final Map<String, String> info;
		final String problem;

		private Side (
			final File directory, final List<Property> packets
			, final Map<String, String> info, final String problem) {

			this.directory = directory;
			this.packets = packets;
			this.model = SaveModel.of(packets);
			this.info = info;
			this.problem = problem;
		}

		static Side read (final File directory) {
			final Map<String, String> info = readInfo(new File(directory, INFO));
			final File world = new File(directory, WORLD);
			if (!world.isFile()) {
				return new Side(directory, new ArrayList<>(), info
					, label(info, directory) + " has no world state (" + WORLD + ") to compare.");
			}

			try {
				final Optional<DeserializedPackets> read =
					new PacketDeserializer(world).deserializeReadOnlyEvenIfShort();
				if (!read.isPresent()) {
					return new Side(directory, new ArrayList<>(), info
						, "The world state of " + label(info, directory) + " could not be read at all.");
				}

				String problem = null;
				if (!read.get().isWhole()) {
					problem = String.format(
						"Only %d of the %d objects in the world state of %s could be read; "
							+ "the comparison covers those."
						, read.get().getPackets().size()
						, ((Number) read.get().getCount().value).intValue()
						, label(info, directory));
				}

				return new Side(directory, read.get().getPackets(), info, problem);
			} catch (final IOException | RuntimeException e) {
				logger.error(e, "Unable to read %s: %s%n", world.getAbsolutePath(), e.toString());
				return new Side(directory, new ArrayList<>(), info
					, "The world state of " + label(info, directory) + " could not be read at all.");
			}
		}

		JSONObject toJSON () {
			return new JSONObject()
				.put("label", label(info, directory))
				.put("scene", info.getOrDefault("SceneTitle", ""))
				.put("date", info.getOrDefault("RealTimestamp", ""))
				.put("userSaveName", info.getOrDefault("UserSaveName", ""))
				.put("playtime", number(info.get("RealtimePlayDurationSeconds")))
				.put("objects", packets.size());
		}
	}

	/** How the save list names a save: player, area and the name typed for it. */
	static String label (final Map<String, String> info, final File directory) {
		final String player = info.getOrDefault("PlayerName", "");
		final String scene = info.getOrDefault("SceneTitle", "");
		if (player.isEmpty() && scene.isEmpty()) {
			return directory.getName();
		}

		final String user = info.getOrDefault("UserSaveName", "");
		return player + " - " + scene + (user.isEmpty() ? "" : " (" + user + ")");
	}

	private static Object number (final String text) {
		try {
			return text == null ? 0 : Long.parseLong(text.trim());
		} catch (final NumberFormatException e) {
			return 0;
		}
	}

	/** Every simple value saveinfo.xml holds, by name. */
	static Map<String, String> readInfo (final File file) {
		if (!file.isFile()) {
			return new LinkedHashMap<>();
		}

		try {
			return SaveInfoXml.read(file);
		} catch (final IOException e) {
			logger.error("Unable to read %s: %s%n", file.getAbsolutePath(), e.getMessage());
			return new LinkedHashMap<>();
		}
	}
}
