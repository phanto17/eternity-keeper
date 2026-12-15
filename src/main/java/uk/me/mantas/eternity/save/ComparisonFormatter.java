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

import com.google.common.primitives.UnsignedInteger;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.SaveDiff.Change;
import uk.me.mantas.eternity.save.SaveDiff.Leaf;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.serializer.properties.SingleDimensionalArrayProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Stateless value formatting, label humanization, and tree-reading helpers
 * shared across {@link SaveComparison} sections. All regexes are pre-compiled
 * once as static constants.
 */
final class ComparisonFormatter {
	/** Places inside one value listed before the rest are only counted. */
	static final int MOST_LEAVES = 8;
	static final String CAPACITY = "Capacity";

	/** A marker for a value with nothing to show but that it changed. */
	static final Object CHANGED = new Object();

	private static final Pattern TRAILING_NUMBER = Pattern.compile("_\\d+$");
	private static final Pattern ANIMAL_COMPANION_SUFFIX = Pattern.compile("(?i)_?Animal_Companion$");
	private static final Pattern PREFAB_EXT = Pattern.compile("(?i)\\.prefab$");
	private static final Pattern INT_TEXT = Pattern.compile("-?\\d{1,15}");
	private static final Pattern CAMEL_LOWER_UPPER = Pattern.compile("(?<=[a-z])(?=[A-Z])");
	private static final Pattern CAMEL_ACRONYM = Pattern.compile("(?<=[A-Z])(?=[A-Z][a-z])");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private static final Set<String> SMALL = new HashSet<>(Arrays.asList(
		"Of", "The", "And", "In", "On", "To", "A", "An", "For", "At", "By"));

	private ComparisonFormatter () {}

	static String unnumbered (final String objectName) {
		return TRAILING_NUMBER.matcher(objectName).replaceFirst("");
	}

	static String prefabOf (final String objectName) {
		return objectName == null ? "" : unnumbered(objectName.replace("(Clone)", "")).trim();
	}

	static String stripAnimalCompanion (final String name) {
		return unnumbered(ANIMAL_COMPANION_SUFFIX.matcher(name).replaceFirst(""));
	}

	/** "Assets/Data/Prefabs/ItemMods/ArmorMods/OfResolve2.prefab" is "Of Resolve2". */
	static String modName (final String path) {
		final String file = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
		return title(PREFAB_EXT.matcher(file).replaceFirst(""));
	}

	static Object fileName (final Object path) {
		if (!(path instanceof String)) {
			return path;
		}

		final String text = (String) path;
		return text.substring(Math.max(text.lastIndexOf('/'), text.lastIndexOf('\\')) + 1);
	}

	static Object infoValue (final String value) {
		if (value == null) {
			return null;
		}

		if (INT_TEXT.matcher(value).matches()) {
			return Long.parseLong(value);
		}

		if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
			return Boolean.parseBoolean(value);
		}

		return value;
	}

	// Days are counted by the calendar, so that the day turns at midnight
	// with the time of day beside it.
	static Object clock (final long seconds, final long start) {
		if (seconds < 0) {
			return null;
		}

		final long day = seconds / 86400 - Math.max(0, start) / 86400 + 1;
		final long time = seconds % 86400;
		return String.format(Locale.ROOT, "day %d, %02d:%02d", day, time / 3600, time % 3600 / 60);
	}

	static String duration (final long seconds) {
		final long days = seconds / 86400;
		final long hours = seconds % 86400 / 3600;
		final long minutes = seconds % 3600 / 60;
		if (days > 0) {
			return days + " d " + hours + " h";
		}

		return hours > 0 ? hours + " h " + minutes + " min" : minutes + " min";
	}

	/** A time held as a whole number of seconds, however the value wraps it. */
	static long seconds (final Property property) {
		final Object value = value(property);
		return value instanceof Number ? ((Number) value).longValue() : -1;
	}

	static Property variableOf (final ComplexProperty packet, final String component, final String variable) {
		if (packet == null) {
			return null;
		}

		final Property list = packet.findProperty("ComponentPackets").orElse(null);
		if (!(list instanceof SingleDimensionalArrayProperty)) {
			return null;
		}

		for (final Object item : ((SingleDimensionalArrayProperty) list).items) {
			if (item instanceof ComplexProperty
				&& component.equals(text((ComplexProperty) item, "TypeString"))) {

				final Property variables = ((ComplexProperty) item).findProperty("Variables").orElse(null);
				if (variables instanceof DictionaryProperty) {
					return ((DictionaryProperty) variables).findEntry(variable).map(p -> (Property) p).orElse(null);
				}
			}
		}

		return null;
	}

	static String text (final ComplexProperty owner, final String field) {
		return owner.findProperty(field)
			.filter(p -> p instanceof SimpleProperty)
			.map(p -> String.valueOf(((SimpleProperty) p).value))
			.orElse("");
	}

	static Map<Object, Property> entries (final Property dictionary) {
		final Map<Object, Property> entries = new LinkedHashMap<>();
		if (dictionary instanceof DictionaryProperty) {
			for (final Map.Entry<Property, Property> entry : ((DictionaryProperty) dictionary).items) {
				if (entry != null) {
					entries.put(SaveDiff.keyOf(entry.getKey()), entry.getValue());
				}
			}
		}

		return entries;
	}

	/**
	 * A value as the comparison shows it: a number, a flag or some text; the
	 * size of a list; null for nothing. Money, a time of day and a stretch of
	 * time are each one number wrapped in an object, and are shown as the
	 * number.
	 */
	static Object value (final Property property) {
		if (SaveDiff.isNull(property)) {
			return null;
		}

		if (property instanceof SimpleProperty) {
			final Object value = ((SimpleProperty) property).value;
			if (value instanceof String && ((String) value).toLowerCase(Locale.ROOT).endsWith(".prefab")) {
				final String path = (String) value;
				final String bare = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
				return title(PREFAB_EXT.matcher(bare).replaceFirst(""));
			}

			if (value instanceof Boolean || value instanceof Number || value instanceof String) {
				return value instanceof Double && ((Double) value).isNaN() ? "NaN" : value;
			}

			if (value instanceof Enum) {
				return title(((Enum<?>) value).name());
			}

			if (value instanceof UnsignedInteger) {
				return ((UnsignedInteger) value).longValue();
			}

			if (value instanceof UUID) {
				return value.toString();
			}

			return value.getClass().isArray() ? CHANGED : String.valueOf(value);
		}

		if (property instanceof CollectionProperty || property instanceof DictionaryProperty
			|| property instanceof SingleDimensionalArrayProperty) {

			return items(property).size();
		}

		if (property instanceof ComplexProperty) {
			final List<Property> fields = ((ComplexProperty) property).properties;
			if (fields.size() == 1 && fields.get(0) instanceof SimpleProperty) {
				return value(fields.get(0));
			}

			final Map<String, Object> xyz = new LinkedHashMap<>();
			for (final Property field : fields) {
				if (field != null && field.name != null && field.name.length() == 1) {
					final char axis = field.name.charAt(0);
					if (axis == 'x' || axis == 'y' || axis == 'z') {
						xyz.put(field.name, value(field));
					}
				}
			}

			if (xyz.size() == 3 && fields.size() == 3) {
				return String.format(Locale.ROOT, "(%.1f, %.1f, %.1f)"
					, number(xyz.get("x")), number(xyz.get("y")), number(xyz.get("z")));
			}
		}

		return CHANGED;
	}

	private static double number (final Object value) {
		return value instanceof Number ? ((Number) value).doubleValue() : 0;
	}

	/** One change as rows: one for a value, one per place for a structure. */
	static List<Row> rows (final String label, final Change change, final String format) {
		final List<Row> rows = new ArrayList<>();
		final Object before = value(change.before);
		final Object after = value(change.after);
		final boolean structure = isStructure(change.before) || isStructure(change.after);

		if (!structure) {
			rows.add(row(label, before, after, format));
			return rows;
		}

		if (change.before instanceof CollectionProperty || change.after instanceof CollectionProperty) {
			if (onlyWords(change.before) && onlyWords(change.after)) {
				return wordRows(label, strings(change.before), strings(change.after));
			}

			if (hasObjects(change.before) || hasObjects(change.after)) {
				final int a = change.before == null ? 0 : items(change.before).size();
				final int b = change.after == null ? 0 : items(change.after).size();
				final Row row = new Row(label, change.before == null ? null : a, change.after == null ? null : b)
					.format("count");
				rows.add(a == b ? row.note("changed") : row);
				return rows;
			}
		}

		final List<Leaf> leaves = SaveDiff.leaves(change.before, change.after).stream()
			.filter(leaf -> !leaf.path.equals("." + CAPACITY))
			.collect(Collectors.toList());
		for (int i = 0; i < leaves.size() && i < MOST_LEAVES; i++) {
			final Leaf leaf = leaves.get(i);
			rows.add(row(label + (leaf.path.isEmpty() ? "" : " · " + path(leaf.path))
				, value(leaf.before), value(leaf.after), format));
		}

		if (leaves.size() > MOST_LEAVES) {
			rows.add(new Row(label, null, null).note(String.format(
				"and %,d more difference%s inside it", leaves.size() - MOST_LEAVES
				, leaves.size() - MOST_LEAVES == 1 ? "" : "s")));
		}

		return rows;
	}

	private static List<Row> wordRows (final String label, final List<String> before, final List<String> after) {
		final List<Row> rows = new ArrayList<>();
		final List<String> gone = minus(before, after);
		final List<String> come = minus(after, before);
		if (gone.isEmpty() && come.isEmpty()) {
			rows.add(new Row(label, null, null).note("the same entries in another order"));
			return rows;
		}

		for (int i = 0; i < gone.size() && rows.size() < MOST_LEAVES; i++) {
			rows.add(new Row(label, gone.get(i), null));
		}

		for (int i = 0; i < come.size() && rows.size() < MOST_LEAVES; i++) {
			rows.add(new Row(label, null, come.get(i)));
		}

		final int more = gone.size() + come.size() - rows.size();
		if (more > 0) {
			rows.add(new Row(label, null, null).note(String.format(
				"and %,d more entr%s", more, more == 1 ? "y" : "ies")));
		}

		return rows;
	}

	private static boolean onlyWords (final Property list) {
		if (list == null) {
			return true;
		}

		if (!(list instanceof CollectionProperty)) {
			return false;
		}

		for (final Property item : items(list)) {
			if (SaveDiff.isNull(item)) {
				continue;
			}

			if (!(item instanceof SimpleProperty)) {
				return false;
			}

			final Object value = ((SimpleProperty) item).value;
			if (!(value instanceof String) && !(value instanceof Enum)) {
				return false;
			}
		}

		return true;
	}

	private static Row row (final String label, final Object before, final Object after, final String format) {
		if (before == CHANGED || after == CHANGED) {
			return new Row(label, null, null).note(before == null ? "added" : after == null ? "removed" : "changed");
		}

		return new Row(label, before, after).format(format);
	}

	private static String path (final String path) {
		return path.startsWith(".") ? path.substring(1) : path;
	}

	private static boolean isStructure (final Property property) {
		if (property instanceof CollectionProperty || property instanceof DictionaryProperty
			|| property instanceof SingleDimensionalArrayProperty) {

			return true;
		}

		if (!(property instanceof ComplexProperty)) {
			return false;
		}

		final Object value = value(property);
		return !(value instanceof Number) && !(value instanceof String) && !(value instanceof Boolean);
	}

	private static boolean hasObjects (final Property property) {
		for (final Property item : items(property)) {
			if (item instanceof ComplexProperty) {
				return true;
			}
		}

		return false;
	}

	/** The items of a list, an array or a dictionary's values. */
	static List<Property> items (final Property property) {
		final List<Property> items = new ArrayList<>();
		if (property instanceof CollectionProperty) {
			items.addAll(((CollectionProperty) property).items);
		} else if (property instanceof DictionaryProperty) {
			((DictionaryProperty) property).items.forEach(entry -> items.add(entry.getValue()));
		} else if (property instanceof SingleDimensionalArrayProperty) {
			for (final Object item : ((SingleDimensionalArrayProperty) property).items) {
				if (item instanceof Property) {
					items.add((Property) item);
				}
			}
		}

		return items;
	}

	/** A list of names, as text. */
	static List<String> strings (final Property list) {
		final List<String> strings = new ArrayList<>();
		for (final Property item : items(list)) {
			final Object value = value(item);
			if (value != null && value != CHANGED) {
				strings.add(String.valueOf(value));
			}
		}

		return strings;
	}

	/** What {@code from} holds that {@code take} does not, counting repeats. */
	static List<String> minus (final List<String> from, final List<String> take) {
		final List<String> rest = new ArrayList<>(take);
		final List<String> left = new ArrayList<>();
		for (final String item : from) {
			if (!rest.remove(item)) {
				left.add(item);
			}
		}

		return left;
	}

	/**
	 * A variable's name as a label, in the editor's sentence case:
	 * "m_CurrentFatigueLevel" is "Current fatigue level", "DTBypass" is "DT bypass".
	 */
	static String words (final String name) {
		final String[] words = split(name);
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < words.length; i++) {
			if (i > 0) {
				out.append(' ');
			}

			final String word = words[i];
			final boolean acronym = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT));
			out.append(i == 0 || acronym ? word : word.toLowerCase(Locale.ROOT));
		}

		return capitalised(out);
	}

	/**
	 * A name as a title: "PathOfTheDamned" is "Path of the Damned",
	 * "InGameGlobal" is "In Game Global".
	 */
	static String title (final String name) {
		final String[] words = split(name);
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < words.length; i++) {
			if (i > 0) {
				out.append(' ');
			}

			out.append(i > 0 && SMALL.contains(words[i]) ? words[i].toLowerCase(Locale.ROOT) : words[i]);
		}

		return capitalised(out);
	}

	private static String[] split (final String name) {
		if (name == null) {
			return new String[0];
		}

		final String bare = name.startsWith("m_") ? name.substring(2) : name;
		String spaced = bare.replace('_', ' ');
		spaced = CAMEL_LOWER_UPPER.matcher(spaced).replaceAll(" ");
		spaced = CAMEL_ACRONYM.matcher(spaced).replaceAll(" ");
		spaced = WHITESPACE.matcher(spaced).replaceAll(" ").trim();
		return spaced.split(" ");
	}

	private static String capitalised (final StringBuilder out) {
		if (out.length() > 0 && Character.isLowerCase(out.charAt(0))) {
			out.setCharAt(0, Character.toUpperCase(out.charAt(0)));
		}

		return out.toString();
	}
}
