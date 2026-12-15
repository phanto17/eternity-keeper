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

import uk.me.mantas.eternity.save.ComparisonContext.Person;
import uk.me.mantas.eternity.save.ComparisonContext.Place;
import uk.me.mantas.eternity.save.ComparisonModel.Group;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.SaveDiff.Change;
import uk.me.mantas.eternity.save.model.SaveObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Builds the Items, Grimoires, and Abilities & Talents sections for
 * {@link SaveComparison}.
 */
final class ComparisonInventorySection {
	/**
	 * Items one group lists before it only counts the rest: two saves of
	 * different playthroughs gain 745 between them, and every one carries an
	 * icon.
	 */
	private static final int MOST_ITEM_ROWS = 200;

	private static final String EQUIPMENT_KEY = "__EQUIPMENT__";

	private static final List<String> ITEM_GROUP_ORDER = Arrays.asList(
		"Gained", "Lost", "Moved", "Quantity", "Enchantments", "Changed", "Rearranged");

	private ComparisonInventorySection () {}

	// ----------------------------------------------------------------- items

	static Section itemSection (final ComparisonContext ctx) {
		final Section section = new Section("items", "Items");
		final Set<String> guids = new LinkedHashSet<>(ctx.placesBefore.keySet());
		guids.addAll(ctx.placesAfter.keySet());

		final List<String> lost = new ArrayList<>();
		final List<String> gained = new ArrayList<>();
		final Set<String> changedContainers = new HashSet<>();

		for (final String guid : guids) {
			final Place before = ctx.placesBefore.get(guid);
			final Place after = ctx.placesAfter.get(guid);
			final String baseItem = (after != null ? after : before).baseItem;
			ctx.claimObject(guid);

			final boolean differs = before == null || after == null
				|| !before.samePlace(after) || before.stack != after.stack;
			if (differs) {
				if (before != null) {
					changedContainers.add(containerKey(before));
				}
				if (after != null) {
					changedContainers.add(containerKey(after));
				}
			}

			if (before == null) {
				gained.add(guid);
			} else if (after == null) {
				lost.add(guid);
			} else if (!before.samePlace(after)) {
				section.group("Moved", null).rows.add(
					itemRow(ctx, baseItem, ctx.describe(before), ctx.describe(after)));
			} else if (before.stack != after.stack) {
				section.group("Quantity", null).rows.add(
					itemRow(ctx, baseItem, ctx.describe(before, true), ctx.describe(after, true)));
			}

			claimItemObjectChanges(ctx, section, guid, baseItem);
		}

		reconcileLostAndGained(ctx, section, lost, gained);

		// The lists the rows above were read from.
		for (final Person person : ctx.people.values()) {
			for (final Change change : ctx.open(person.id, ComparisonInventorySection::isItemList)) {
				ctx.claim(change);
				if (!changedContainers.contains(containerKey(person.id, change.component))) {
					section.group("Rearranged", null).rows.add(
						new Row(containerName(person, change.component), null, null)
							.note("the same items in another order"));
				}
			}
		}

		section.groups.sort((a, b) ->
			Integer.compare(ITEM_GROUP_ORDER.indexOf(a.title), ITEM_GROUP_ORDER.indexOf(b.title)));

		for (final Group group : section.groups) {
			final int more = group.rows.size() - MOST_ITEM_ROWS;
			if (more > 0) {
				group.rows.subList(MOST_ITEM_ROWS, group.rows.size()).clear();
				group.rows.add(new Row(String.format("%,d more", more), null, null)
					.note("not listed, to keep this readable"));
			}

			for (final Row row : group.rows) {
				if (row.item != null) {
					row.icon = ctx.iconOf(row.item);
				}
			}
		}

		return section;
	}

	private static void claimItemObjectChanges (
		final ComparisonContext ctx, final Section section, final String guid, final String baseItem) {

		for (final Change change : ctx.open(guid, c -> true)) {
			if (change.variable.equals("Mods") && reordered(change)) {
				ctx.bookkeeping(change, "Mods");
				continue;
			}

			ctx.claim(change);
			if (change.component.isEmpty()) {
				continue;
			}

			if (change.variable.equals("Mods")) {
				final List<String> before = ComparisonFormatter.strings(change.before);
				final List<String> after = ComparisonFormatter.strings(change.after);
				for (final String mod : ComparisonFormatter.minus(before, after)) {
					section.group("Enchantments", null).rows.add(
						itemRow(ctx, baseItem, ComparisonFormatter.modName(mod), null));
				}

				for (final String mod : ComparisonFormatter.minus(after, before)) {
					section.group("Enchantments", null).rows.add(
						itemRow(ctx, baseItem, null, ComparisonFormatter.modName(mod)));
				}

				continue;
			}

			ComparisonFormatter.rows(
					ctx.itemName(baseItem) + " · " + ComparisonFormatter.words(change.variable)
					, change, null)
				.forEach(section.group("Changed", null).rows::add);
		}
	}

	/**
	 * Matches re-created items between {@code lost} and {@code gained} in
	 * {@code O(|lost| + |gained|)} using FIFO buckets per pass:
	 * <ol>
	 *   <li>Same item, same place, same stack — unchanged (silently dropped).</li>
	 *   <li>Same item, same place, different stack — quantity change.</li>
	 *   <li>Same item, different place — moved.</li>
	 * </ol>
	 */
	private static void reconcileLostAndGained (
		final ComparisonContext ctx, final Section section
		, final List<String> lost, final List<String> gained) {

		final Set<String> matchedGained = new HashSet<>();

		// Pass 1: exact same item, place, and stack size.
		final Map<String, Deque<String>> exactBuckets = new HashMap<>();
		for (final String guid : gained) {
			final Place is = ctx.placesAfter.get(guid);
			exactBuckets.computeIfAbsent(exactKey(is), k -> new ArrayDeque<>()).addLast(guid);
		}

		for (final Iterator<String> it = lost.iterator(); it.hasNext();) {
			final Place was = ctx.placesBefore.get(it.next());
			final Deque<String> matches = exactBuckets.get(exactKey(was));
			if (matches != null && !matches.isEmpty()) {
				matchedGained.add(matches.pollFirst());
				it.remove();
			}
		}

		// Pass 2: same item and place, different stack size -> Quantity.
		final Map<String, Deque<String>> placeBuckets = new HashMap<>();
		for (final String guid : gained) {
			if (!matchedGained.contains(guid)) {
				final Place is = ctx.placesAfter.get(guid);
				placeBuckets.computeIfAbsent(placeKey(is), k -> new ArrayDeque<>()).addLast(guid);
			}
		}

		for (final Iterator<String> it = lost.iterator(); it.hasNext();) {
			final Place was = ctx.placesBefore.get(it.next());
			final Deque<String> matches = placeBuckets.get(placeKey(was));
			if (matches != null && !matches.isEmpty()) {
				final String matched = matches.pollFirst();
				matchedGained.add(matched);
				final Place is = ctx.placesAfter.get(matched);
				section.group("Quantity", null).rows.add(
					itemRow(ctx, is.baseItem, ctx.describe(was, true), ctx.describe(is, true)));
				it.remove();
			}
		}

		// Pass 3: same item in a different place -> Moved.
		final Map<String, Deque<String>> itemBuckets = new HashMap<>();
		for (final String guid : gained) {
			if (!matchedGained.contains(guid)) {
				final Place is = ctx.placesAfter.get(guid);
				itemBuckets.computeIfAbsent(ItemCatalog.keyOf(is.baseItem), k -> new ArrayDeque<>())
					.addLast(guid);
			}
		}

		for (final Iterator<String> it = lost.iterator(); it.hasNext();) {
			final Place was = ctx.placesBefore.get(it.next());
			final Deque<String> matches = itemBuckets.get(ItemCatalog.keyOf(was.baseItem));
			if (matches != null && !matches.isEmpty()) {
				final String matched = matches.pollFirst();
				matchedGained.add(matched);
				final Place is = ctx.placesAfter.get(matched);
				section.group("Moved", null).rows.add(
					itemRow(ctx, is.baseItem, ctx.describe(was), ctx.describe(is)));
				it.remove();
			}
		}

		for (final String guid : lost) {
			final Place was = ctx.placesBefore.get(guid);
			section.group("Lost", null).rows.add(itemRow(ctx, was.baseItem, ctx.describe(was), null));
		}

		for (final String guid : gained) {
			if (!matchedGained.contains(guid)) {
				final Place is = ctx.placesAfter.get(guid);
				section.group("Gained", null).rows.add(itemRow(ctx, is.baseItem, null, ctx.describe(is)));
			}
		}
	}

	private static String exactKey (final Place place) {
		return placeKey(place) + "\u0000" + place.stack;
	}

	private static String placeKey (final Place place) {
		return ItemCatalog.keyOf(place.baseItem) + "\u0000" + place.holder + "\u0000" + place.where;
	}

	private static String containerKey (final Place place) {
		final String slot = ComparisonContext.CONTAINERS.containsValue(place.where)
			? place.where : EQUIPMENT_KEY;
		return place.holder + "|" + slot;
	}

	private static String containerKey (final String holder, final String component) {
		return holder + "|" + ComparisonContext.CONTAINERS.getOrDefault(component, EQUIPMENT_KEY);
	}

	private static Row itemRow (
		final ComparisonContext ctx, final String baseItem, final Object before, final Object after) {

		final Row row = new Row(ctx.itemName(baseItem), before, after);
		row.item = baseItem;
		return row;
	}

	private static boolean reordered (final Change change) {
		final List<String> before = ComparisonFormatter.strings(change.before);
		final List<String> after = ComparisonFormatter.strings(change.after);
		return ComparisonFormatter.minus(before, after).isEmpty()
			&& ComparisonFormatter.minus(after, before).isEmpty();
	}

	private static boolean isItemList (final Change change) {
		if (ComparisonContext.CONTAINERS.containsKey(change.component)) {
			return change.variable.equals("ItemList") || change.variable.equals("SerializedItemList");
		}

		return change.component.equals("Equipment")
			&& (change.variable.equals("EquipmentSetSerialized")
				|| change.variable.equals("WeaponSetsSerialized"));
	}

	private static String containerName (final Person person, final String component) {
		final String where = ComparisonContext.CONTAINERS.get(component);
		if (where == null) {
			return person.name + " · worn and held";
		}

		return "pack".equals(where) || "quick slot".equals(where) ? person.name + " · " + where : where;
	}

	// ------------------------------------------------------------- grimoires

	static Section grimoireSection (final ComparisonContext ctx) {
		final Section section = new Section("grimoires", "Grimoires");
		final Set<String> ids = new LinkedHashSet<>(ctx.diff.before.keySet());
		ids.addAll(ctx.diff.after.keySet());

		for (final String id : ids) {
			final List<Change> changes = ctx.open(id, "Grimoire");
			if (changes.isEmpty()) {
				continue;
			}

			final Place place = ctx.placesAfter.containsKey(id)
				? ctx.placesAfter.get(id) : ctx.placesBefore.get(id);
			final String title = place != null ? ctx.itemName(place.baseItem) : ctx.objectTitle(id);
			final String holder = ctx.personByObjectName.get(
				ComparisonFormatter.text(ctx.packetOf(id), "Parent"));
			final Group group = section.group(title, place != null ? ctx.describe(place)
				: holder != null ? ctx.personName(holder) : ctx.areaOf(id));

			for (final Change change : changes) {
				ctx.claim(change);
				if (change.variable.equals("SerializedSpells")) {
					continue;
				}

				if (!change.variable.equals("SerializedSpellNames")) {
					group.rows.addAll(
						ComparisonFormatter.rows(ComparisonFormatter.words(change.variable), change, null));
					continue;
				}

				final List<String> before = ComparisonFormatter.strings(change.before);
				final List<String> after = ComparisonFormatter.strings(change.after);
				final TreeMap<String, Row> spells = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
				for (final String spell : ComparisonFormatter.minus(before, after)) {
					final String name = ComparisonContext.abilityName(spell);
					spells.put(name, new Row(name, "in the book", null));
				}

				for (final String spell : ComparisonFormatter.minus(after, before)) {
					final String name = ComparisonContext.abilityName(spell);
					spells.put(name, new Row(name, null, "in the book"));
				}

				group.rows.addAll(spells.values());
			}
		}

		return section;
	}

	// ------------------------------------------------------------- abilities

	static Section abilitySection (final ComparisonContext ctx) {
		final Section section = new Section("abilities", "Abilities and talents");
		final Map<String, Map<String, SaveObject>> beforeAll =
			AbilityManager.abilitiesByOwner(ctx.first.model);
		final Map<String, Map<String, SaveObject>> afterAll =
			AbilityManager.abilitiesByOwner(ctx.second.model);

		for (final Person person : ctx.peopleInOrder()) {
			final Map<String, SaveObject> before = person.nameBefore == null
				? Collections.emptyMap()
				: beforeAll.getOrDefault(person.nameBefore, Collections.emptyMap());
			final Map<String, SaveObject> after = person.nameAfter == null
				? Collections.emptyMap()
				: afterAll.getOrDefault(person.nameAfter, Collections.emptyMap());

			final List<Row> rows = new ArrayList<>();
			final List<String> lost = new ArrayList<>();
			final List<String> learned = new ArrayList<>();
			for (final Map.Entry<String, SaveObject> ability : before.entrySet()) {
				if (!after.containsKey(ability.getKey())) {
					lost.add(ComparisonFormatter.prefabOf(ability.getValue().name()));
					changedHands(ctx, ability.getKey().toLowerCase(Locale.ROOT));
				}
			}

			for (final Map.Entry<String, SaveObject> ability : after.entrySet()) {
				if (!before.containsKey(ability.getKey())) {
					learned.add(ComparisonFormatter.prefabOf(ability.getValue().name()));
					changedHands(ctx, ability.getKey().toLowerCase(Locale.ROOT));
				}
			}

			for (final String prefab : ComparisonFormatter.minus(lost, learned)) {
				rows.add(new Row(ComparisonContext.abilityName(prefab)
					, ComparisonContext.abilityKind(prefab, "ability"), null));
			}

			for (final String prefab : ComparisonFormatter.minus(learned, lost)) {
				rows.add(new Row(ComparisonContext.abilityName(prefab)
					, null, ComparisonContext.abilityKind(prefab, "ability")));
			}

			ctx.open(person.id, "CharacterStats", "m_serializedTalents").ifPresent(change -> {
				ctx.claim(change);
				final List<String> prev = ComparisonFormatter.strings(change.before);
				final List<String> next = ComparisonFormatter.strings(change.after);
				for (final String talent : ComparisonFormatter.minus(prev, next)) {
					rows.add(new Row(ComparisonContext.abilityName(talent), "talent", null));
				}

				for (final String talent : ComparisonFormatter.minus(next, prev)) {
					rows.add(new Row(ComparisonContext.abilityName(talent), null, "talent"));
				}
			});

			if (!rows.isEmpty()) {
				section.group(person.name, person.kind).rows.addAll(rows);
			}
		}

		return section;
	}

	private static void changedHands (final ComparisonContext ctx, final String id) {
		ctx.claimObject(id);
		ctx.open(id, change -> (change.component.isEmpty() && change.variable.equals("Parent"))
			|| change.variable.equals("Owner")).forEach(ctx::claim);
	}
}
