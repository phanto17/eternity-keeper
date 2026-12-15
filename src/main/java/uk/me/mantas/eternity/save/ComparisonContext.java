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

import org.json.JSONObject;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.save.ComparisonModel.Side;
import uk.me.mantas.eternity.save.SaveDiff.Change;
import uk.me.mantas.eternity.save.SaveDiff.Leaf;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.ItemContainer;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Shared state, claim ledger, bookkeeping noise filter, character index, and
 * item-location index for one {@link SaveComparison} run.
 */
final class ComparisonContext {
	static final Map<String, String> CONTAINERS = new LinkedHashMap<>();
	static {
		CONTAINERS.put("PlayerInventory", "pack");
		CONTAINERS.put("Inventory", "pack");
		CONTAINERS.put("QuickbarInventory", "quick slot");
		CONTAINERS.put("StashInventory", "Stash");
		CONTAINERS.put("QuestInventory", "Quest items");
		CONTAINERS.put("CraftingInventory", "Crafting bag");
	}

	private static final Set<String> PLACE_FIELDS =
		new HashSet<>(Arrays.asList("Location", "Rotation", "LevelName"));

	// Values the game keeps changing as it runs, which differ between any two
	// saves and say nothing about what happened.
	private static final Set<String> BOOKKEEPING = new HashSet<>(Arrays.asList(
		"Faction.CurrentTeamInstance"
		, "CharacterStats.m_availableStatusEffectID"
		, "CharacterStats.m_noiseLevel"
		, "GameState.AutosaveCycleNumber"
		, "WorldTime.RealWorldPlayTime"
		, "FatigueWhispers.m_DesiredVolume"
		, "Trap.m_selfDestructStartTime"
		, "AchievementTracker.m_trackedAchievementStatCount"
		, "AchievementTracker.m_trackedUniqueValues"));

	/** A character either save holds. */
	static final class Person {
		final String id;
		/** Their object's name in each save; the game renumbers it on every load. */
		String nameBefore;
		String nameAfter;
		String name;
		String kind;
		int slot = 99;
		boolean player;

		Person (final String id) {
			this.id = id;
		}
	}

	/** Where one item is: whose, in what, and how many. */
	static final class Place {
		final String holder;
		final String where;
		final boolean shared;
		final int stack;
		final String baseItem;

		Place (
			final String holder, final String where, final boolean shared
			, final int stack, final String baseItem) {

			this.holder = holder;
			this.where = where;
			this.shared = shared;
			this.stack = stack;
			this.baseItem = baseItem;
		}

		boolean samePlace (final Place other) {
			return Objects.equals(holder, other.holder) && where.equals(other.where);
		}
	}

	final Side first;
	final Side second;
	final SaveDiff diff;

	final Map<String, List<Change>> changesByObject = new LinkedHashMap<>();
	final Set<Change> claimed = Collections.newSetFromMap(new IdentityHashMap<>());
	final Set<String> claimedObjects = new HashSet<>();
	int shown = 0;

	final Set<String> placesChanged = new HashSet<>();
	int bookkeeping = 0;
	final Map<String, Integer> bookkeepingNames = new TreeMap<>();
	int leftOut = 0;
	int maps = 0;

	final Map<String, Person> people = new LinkedHashMap<>();
	final Map<String, String> personByObjectName = new HashMap<>();
	final Map<String, String> idsBefore;
	final Map<String, String> idsAfter;
	final Map<String, Place> placesBefore;
	final Map<String, Place> placesAfter;
	final JSONObject icons = new JSONObject();

	ComparisonContext (final Side first, final Side second) {
		this.first = first;
		this.second = second;
		this.diff = SaveDiff.between(first.packets, second.packets);
		for (final Change change : diff.changes) {
			changesByObject.computeIfAbsent(change.id, id -> new ArrayList<>()).add(change);
		}

		this.idsBefore = idsByName(diff.before);
		this.idsAfter = idsByName(diff.after);
		findPeople(first.model, true);
		findPeople(second.model, false);
		this.placesBefore = places(first.model);
		this.placesAfter = places(second.model);
	}

	private static Map<String, String> idsByName (final Map<String, ComplexProperty> objects) {
		final Map<String, String> ids = new HashMap<>();
		for (final Map.Entry<String, ComplexProperty> object : objects.entrySet()) {
			ids.putIfAbsent(ComparisonFormatter.text(object.getValue(), "ObjectName"), object.getKey());
		}

		return ids;
	}

	// ---------------------------------------------------------------- claims

	boolean claim (final Change change) {
		if (!claimed.add(change)) {
			return false;
		}

		shown++;
		return true;
	}

	boolean claimObject (final String id) {
		if ((!diff.added.contains(id) && !diff.removed.contains(id)) || !claimedObjects.add(id)) {
			return false;
		}

		shown++;
		return true;
	}

	/** One object's differences no section has explained yet. */
	List<Change> open (final String id, final Predicate<Change> which) {
		return changesByObject.getOrDefault(id, Collections.emptyList()).stream()
			.filter(change -> !claimed.contains(change))
			.filter(which)
			.collect(Collectors.toList());
	}

	List<Change> open (final String id, final String component) {
		return open(id, change -> change.component.equals(component));
	}

	Optional<Change> open (final String id, final String component, final String variable) {
		return open(id, change -> change.component.equals(component) && change.variable.equals(variable))
			.stream().findFirst();
	}

	// ------------------------------------------------------------- left out

	void leaveOut () {
		for (final Change change : diff.changes) {
			if (change.component.isEmpty() && PLACE_FIELDS.contains(change.variable)) {
				claimed.add(change);
				placesChanged.add(change.id);
				leftOut++;
			} else if (change.variable.toLowerCase(Locale.ROOT).contains("timer")
				|| BOOKKEEPING.contains(change.component + "." + change.variable)) {

				bookkeeping(change, change.variable);
			} else if (renumbered(change)) {
				bookkeeping(change, change.variable);
			} else if (onlyCapacity(change)) {
				bookkeeping(change, ComparisonFormatter.CAPACITY);
			}
		}
	}

	void bookkeeping (final Change change, final String name) {
		claimed.add(change);
		bookkeeping++;
		bookkeepingNames.merge(name, 1, Integer::sum);
		leftOut++;
	}

	private boolean renumbered (final Change change) {
		if (!change.component.isEmpty()) {
			return false;
		}

		final String before = String.valueOf(ComparisonFormatter.value(change.before));
		final String after = String.valueOf(ComparisonFormatter.value(change.after));
		if (change.variable.equals("ObjectName")) {
			return ComparisonFormatter.unnumbered(before).equals(ComparisonFormatter.unnumbered(after));
		}

		if (change.variable.equals("Parent")) {
			final String was = idsBefore.get(before);
			return was != null && was.equals(idsAfter.get(after));
		}

		return false;
	}

	private static boolean onlyCapacity (final Change change) {
		if (!(change.before instanceof CollectionProperty) || !(change.after instanceof CollectionProperty)) {
			return false;
		}

		final List<Leaf> leaves = SaveDiff.leaves(change.before, change.after);
		return !leaves.isEmpty()
			&& leaves.stream().allMatch(leaf -> leaf.path.equals("." + ComparisonFormatter.CAPACITY));
	}

	// ---------------------------------------------------------------- people

	private void findPeople (final SaveModel model, final boolean before) {
		for (final SaveObject object : model.objects()) {
			final String objectId = object.id();
			final String objectName = object.name();
			if (objectId == null || objectName == null) {
				continue;
			}

			final String lower = objectName.toLowerCase(Locale.ROOT);
			final boolean party = lower.startsWith("player_") || lower.startsWith("companion_");
			final Optional<Component> stats = object.component("CharacterStats");
			if (!stats.isPresent()
				|| (!party && !object.component("PartyMemberStats").isPresent())) {

				continue;
			}

			final String id = objectId.toLowerCase(Locale.ROOT);
			final Person person = people.computeIfAbsent(id, Person::new);
			personByObjectName.put(objectName, id);
			if (before) {
				person.nameBefore = objectName;
			} else {
				person.nameAfter = objectName;
			}

			person.player = lower.startsWith("player_");
			person.name = party ? nameOf(objectName, stats.get()) : petName(objectName, stats.get());
			person.kind = person.player ? "Main character"
				: !party ? (lower.contains("animal_companion") ? "Animal companion" : "Party member")
				: lower.startsWith("companion_generic") ? "Hired adventurer"
				: lower.contains("_stored") ? "Companion (roster copy)"
				: "Companion";

			object.component("PartyMemberAI")
				.flatMap(ai -> ai.getInt("AssignedSlot"))
				.ifPresent(slot -> person.slot = slot);
		}
	}

	private static String nameOf (final String objectName, final Component stats) {
		final Optional<String> override = stats.getString("OverrideName")
			.filter(value -> !value.isEmpty());
		if (override.isPresent()) {
			return override.get();
		}

		final String name = EKUtils.extractCharacterName(objectName);
		return CompanionRegistry.displayNameFor(objectName, "").orElse(name);
	}

	private static String petName (final String objectName, final Component stats) {
		final Optional<String> override = stats.getString("OverrideName")
			.filter(value -> !value.isEmpty());
		if (override.isPresent()) {
			return override.get();
		}

		return ComparisonFormatter.title(
			ComparisonFormatter.stripAnimalCompanion(EKUtils.extractCharacterName(objectName)));
	}

	List<Person> peopleInOrder () {
		final List<Person> ordered = new ArrayList<>(people.values());
		ordered.sort((a, b) -> {
			if (a.player != b.player) {
				return a.player ? -1 : 1;
			}

			if (a.slot != b.slot) {
				return Integer.compare(a.slot, b.slot);
			}

			return a.name.compareToIgnoreCase(b.name);
		});

		return ordered;
	}

	String personName (final String id) {
		final Person person = id == null ? null : people.get(id.toLowerCase(Locale.ROOT));
		return person == null ? "someone no longer in the save" : person.name;
	}

	// ---------------------------------------------------------------- places

	private Map<String, Place> places (final SaveModel model) {
		final Map<String, String> names = new HashMap<>();
		for (final SaveObject object : model.objects()) {
			final String id = object.id();
			final String name = object.name();
			if (id != null && name != null) {
				names.put(id.toLowerCase(Locale.ROOT), name);
			}
		}

		final Map<String, Place> places = new LinkedHashMap<>();
		for (final SaveObject object : model.objects()) {
			final String id = object.id();
			if (id == null || !people.containsKey(id.toLowerCase(Locale.ROOT))) {
				continue;
			}

			final String holder = id.toLowerCase(Locale.ROOT);
			for (final Map.Entry<String, String> container : CONTAINERS.entrySet()) {
				final Optional<ItemContainer> bag = object.component(container.getKey())
					.flatMap(Component::itemContainer);
				if (!bag.isPresent()) {
					continue;
				}

				final boolean shared = !"pack".equals(container.getValue())
					&& !"quick slot".equals(container.getValue());

				final int count = bag.get().pairedSize();
				for (int i = 0; i < count; i++) {
					final ItemContainer.Entry entry = bag.get().entry(i);
					final String rawGuid = bag.get().guid(i);
					if (!entry.isValid() || rawGuid == null) {
						continue;
					}

					final String guid = rawGuid.toLowerCase(Locale.ROOT);
					places.put(guid, new Place(holder, container.getValue(), shared, entry.stackSize()
						, baseItem(entry.baseItem().orElse(null), names.get(guid))));
				}
			}

			final Optional<Component> equipment = object.component("Equipment");
			if (!equipment.isPresent()) {
				continue;
			}

			final List<String> worn = InventoryExtractor.guidStrings(
				equipment.get().collection("EquipmentSetSerialized").orElse(null));
			for (int i = 0; i < worn.size(); i++) {
				final String guid = worn.get(i).toLowerCase(Locale.ROOT);
				if (names.containsKey(guid)) {
					places.put(guid, new Place(holder, EquipmentSlots.label(i)
						, false, 1, baseItem(null, names.get(guid))));
				}
			}

			final List<String> held = InventoryExtractor.guidStrings(
				equipment.get().collection("WeaponSetsSerialized").orElse(null));
			for (int i = 0; i < held.size(); i++) {
				final String guid = held.get(i).toLowerCase(Locale.ROOT);
				if (names.containsKey(guid)) {
					places.put(guid, new Place(holder, EquipmentSlots.weaponHandPlace(i)
						, false, 1, baseItem(null, names.get(guid))));
				}
			}
		}

		return places;
	}

	private static String baseItem (final String path, final String objectName) {
		if (path != null && !path.isEmpty()) {
			return path;
		}

		return objectName == null ? "" : objectName.replace("(Clone)", "").trim();
	}

	// --------------------------------------------------------------- lookups

	String itemName (final String baseItem) {
		final Optional<ItemCatalog.Entry> entry = ItemCatalog.getInstance().lookup(baseItem);
		return entry.isPresent() && !entry.get().name.isEmpty()
			? entry.get().name : InventoryExtractor.prettifyItemName(baseItem);
	}

	String iconOf (final String baseItem) {
		final String key = ItemCatalog.keyOf(baseItem);
		if (!icons.has(key)) {
			ItemCatalog.getInstance().lookup(baseItem)
				.filter(entry -> !entry.icon.isEmpty())
				.map(entry -> ItemCatalog.getInstance().iconData(entry.icon))
				.filter(data -> !data.isEmpty())
				.ifPresent(data -> icons.put(key, data));
		}

		return icons.has(key) ? key : null;
	}

	String describe (final Place place) {
		return describe(place, false);
	}

	String describe (final Place place, final boolean count) {
		final String where = place.shared ? place.where : personName(place.holder) + " · " + place.where;
		return place.stack > 1 || count ? where + " · ×" + place.stack : where;
	}

	static String abilityName (final String prefab) {
		final Optional<AbilityCatalog.Entry> entry = AbilityCatalog.getInstance().lookup(prefab);
		return entry.isPresent() && !entry.get().name.isEmpty()
			? entry.get().name : prefab.replace('_', ' ').trim();
	}

	static String abilityKind (final String prefab, final String otherwise) {
		return AbilityCatalog.getInstance().lookup(prefab)
			.map(entry -> entry.kind)
			.filter(kind -> kind != null && !kind.isEmpty())
			.orElse(otherwise);
	}

	/** The ID of an object either save holds whose name passes {@code test}. */
	String objectNamed (final Predicate<String> test) {
		for (final Map<String, ComplexProperty> objects : Arrays.asList(diff.after, diff.before)) {
			for (final Map.Entry<String, ComplexProperty> object : objects.entrySet()) {
				if (test.test(ComparisonFormatter.text(object.getValue(), "ObjectName"))) {
					return object.getKey();
				}
			}
		}

		return null;
	}

	/** An object's name as words: "InGameGlobal(Clone)" is "In Game Global". */
	String objectTitle (final String id) {
		final Person person = people.get(id);
		if (person != null) {
			return person.name;
		}

		final ComplexProperty packet = packetOf(id);
		final String name = packet == null ? id : ComparisonFormatter.text(packet, "ObjectName");
		return ComparisonFormatter.title(ComparisonFormatter.prefabOf(name));
	}

	/** An object as the second save holds it, else as the first did. */
	ComplexProperty packetOf (final String id) {
		return diff.after.containsKey(id) ? diff.after.get(id) : diff.before.get(id);
	}

	String areaOf (final String id) {
		final ComplexProperty packet = packetOf(id);
		if (packet == null) {
			return null;
		}

		final String area = VendorStock.areaName(ComparisonFormatter.text(packet, "LevelName"));
		return area.isEmpty() || area.equals("null") ? null : area;
	}
}
