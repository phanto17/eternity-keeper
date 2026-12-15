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

import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.io.AtomicFiles;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.GuidList;
import uk.me.mantas.eternity.save.model.ItemContainer;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.ShortReadException;
import uk.me.mantas.eternity.serializer.properties.Property;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One character's gear as a file, and putting it on someone else -- in the
 * same save, or in another playthrough altogether.
 *
 * <p>A loadout is what a character wears, the weapons in their sets and what
 * they keep in their quick slots: not their pack, not what they know. The file
 * is a packet file like a {@code .chr} -- the character's own object first,
 * whose slot lists say which item sat where, then each of those items' own
 * objects, enchantments, soulbinding and a grimoire's spells included -- so
 * nothing about an item is lost and nothing new had to be written to read it.
 *
 * <p>What goes on is always a copy with an ID of its own, so the same file can
 * go on twice, or into the save it came from; what it replaces goes to the
 * stash. Each item is judged on its own against {@link InventoryRules}, and
 * {@link InventoryManager} applies all moves in one pass against the already
 * deserialized world state.
 *
 * <p>A copy names none of the other objects its original did. An item whose
 * enchantment grants an ability lists that ability's object by ID
 * ({@code Equippable.AbilityModGuids}), and a pet its summoned creature
 * ({@code Summon.m_summons}); when the game finds none by those IDs it makes
 * its own -- {@code ItemModComponent.Initialize} for an enchantment,
 * {@code Summon.PerformSummoning} for a worn pet -- where a copy in the save
 * it came from would otherwise have tied two items to one object.
 */
public final class Loadout {
	private static final Logger logger = Logger.getLogger(Loadout.class);

	/** What a loadout file is called. */
	public static final String EXTENSION = "loadout";

	private static final String WORLD = "MobileObjects.save";
	private static final String STASH = "StashInventory";
	private static final String QUICK = "QuickbarInventory";

	/** Where an item goes: a worn slot, a hand of a weapon set, a quick slot. */
	public enum Kind { WORN, WEAPON, QUICK }

	/** One item of the loadout, and the slot it came from. */
	public static final class Slot {
		public final Kind kind;
		/** The worn slot (0-10), the hand (0-7, two to a set) or the quick slot's tile. */
		public final int index;
		/** Its ID in the file. */
		public final String guid;
		/** "Ring_PREORDER_Gauns_Pledge". */
		public final String prefab;
		/** The prefab's path as an inventory entry records it, where the file had one. */
		public final String baseItem;
		public final int stack;
		/** Whom it is soulbound to, or empty. */
		public final String boundTo;

		Slot (
			final Kind kind, final int index, final String guid, final String prefab
			, final String baseItem, final int stack, final String boundTo) {

			this.kind = kind;
			this.index = index;
			this.guid = guid;
			this.prefab = prefab;
			this.baseItem = baseItem;
			this.stack = stack;
			this.boundTo = boundTo;
		}

		/** "chest", "weapon set II, off hand", "quick slot 3". */
		public String place () {
			switch (kind) {
				case WORN:
					return EquipmentSlots.label(index);
				case WEAPON:
					return EquipmentSlots.weaponHandPlace(index);
				default:
					return "quick slot " + (index + 1);
			}
		}
	}

	/** One item against one character: whether it goes on, and what it replaces. */
	public static final class Fit {
		public final Slot slot;
		/** Why it cannot go on, or null when it can. */
		public final String reason;
		/** What it takes the place of, which goes to the stash, or null. */
		public final String replaces;

		Fit (final Slot slot, final String reason, final String replaces) {
			this.slot = slot;
			this.reason = reason;
			this.replaces = replaces;
		}
	}

	/** Putting a loadout on one character, slot by slot. */
	public static final class Plan {
		public final List<Fit> fits;
		/**
		 * What comes off a weapon set the loadout puts on whole, to the stash:
		 * a hand the loadout leaves empty, so the set ends up as it was saved.
		 */
		public final List<String> cleared;

		Plan (final List<Fit> fits, final List<String> cleared) {
			this.fits = Collections.unmodifiableList(fits);
			this.cleared = Collections.unmodifiableList(cleared);
		}

		/** How many items go on. */
		public int fitting () {
			int fitting = 0;
			for (final Fit fit : fits) {
				if (fit.reason == null) {
					fitting++;
				}
			}

			return fitting;
		}
	}

	private final File file;
	public final String characterId;
	public final String characterName;
	public final String characterClass;
	public final List<Slot> slots;

	private Loadout (
		final File file, final String characterId, final String characterName
		, final String characterClass, final List<Slot> slots) {

		this.file = file;
		this.characterId = characterId;
		this.characterName = characterName;
		this.characterClass = characterClass;
		this.slots = Collections.unmodifiableList(slots);
	}

	// ---------------------------------------------------------------- saving

	/**
	 * Writes {@code characterId}'s gear in the save to {@code file}.
	 *
	 * @return how many items it holds; 0 when they wear and hold nothing, and
	 *         then no file is written
	 * @throws ShortReadException when the save could be read only in part
	 */
	public static int save (final File saveDirectory, final String characterId, final File file)
		throws IOException {

		final DeserializedPackets read = worldOf(saveDirectory);
		final SaveModel save = SaveModel.of(read);
		final SaveObject character = save.object(characterId)
			.orElseThrow(() -> new IOException("There is no such character in this save."));

		final List<Property> objects = new ArrayList<>();
		objects.add(character.property());
		for (final String guid : gearOf(character)) {
			save.object(guid)
				.map(SaveObject::property)
				.filter(item -> !objects.contains(item))
				.ifPresent(objects::add);
		}

		if (objects.size() < 2) {
			return 0;
		}

		// Into a sibling first: the serializer appends (invariant 13), and a
		// write that fails half-way must not leave something that reads as a
		// loadout, nor take an older file of the same name with it.
		final File directory = file.getAbsoluteFile().getParentFile();
		final File partial = File.createTempFile("EK-loadout", ".partial", directory);
		try {
			new DeserializedPackets(objects, read.getCount()).reserialize(partial);
			AtomicFiles.moveReplace(partial, file);
		} finally {
			if (partial.exists() && !partial.delete()) {
				logger.error("Unable to remove %s.%n", partial.getAbsolutePath());
			}
		}

		return objects.size() - 1;
	}

	/** Every item ID a character wears, holds or keeps in a quick slot, in that order. */
	private static List<String> gearOf (final SaveObject character) {
		final List<String> gear = new ArrayList<>();
		gear.addAll(guidsLower(character, "Equipment", "EquipmentSetSerialized"));
		gear.addAll(guidsLower(character, "Equipment", "WeaponSetsSerialized"));
		gear.addAll(guidsLower(character, QUICK, "SerializedItemList"));
		gear.removeIf(String::isEmpty);
		return gear;
	}

	// --------------------------------------------------------------- reading

	/** Reads a loadout file; anything else is refused in words. */
	public static Loadout read (final File file) throws IOException {
		if (!file.isFile()) {
			throw new FileNotFoundException(file.getAbsolutePath());
		}

		final Optional<DeserializedPackets> read;
		try {
			read = new PacketDeserializer(file).deserialize();
		} catch (final ShortReadException e) {
			throw new IOException(file.getName() + " is damaged: only part of it could be read.");
		} catch (final RuntimeException e) {
			throw notALoadout(file);
		}

		if (!read.isPresent() || read.get().getPackets().size() < 2) {
			throw notALoadout(file);
		}

		final SaveModel packets = SaveModel.of(read.get());
		final Optional<SaveObject> object = SaveObject.of(read.get().getPackets().get(0));
		if (!object.isPresent()
			|| !object.get().component("Equipment").isPresent()
			|| !object.get().component("CharacterStats").isPresent()) {

			throw notALoadout(file);
		}

		final SaveObject character = object.get();
		final List<Slot> slots = new ArrayList<>();
		final List<String> worn = guidsLower(character, "Equipment", "EquipmentSetSerialized");
		for (int i = 0; i < worn.size(); i++) {
			slot(packets, Kind.WORN, i, worn.get(i), null, 1).ifPresent(slots::add);
		}

		final List<String> held = guidsLower(character, "Equipment", "WeaponSetsSerialized");
		for (int i = 0; i < held.size(); i++) {
			slot(packets, Kind.WEAPON, i, held.get(i), null, 1).ifPresent(slots::add);
		}

		character.component(QUICK).flatMap(Component::itemContainer).ifPresent(quick -> {
			for (int i = 0; i < quick.pairedSize(); i++) {
				final ItemContainer.Entry entry = quick.entry(i);
				slot(packets, Kind.QUICK, entry.slot().orElse(i), key(quick.guid(i))
					, entry.baseItem().orElse(null), entry.stackSize()).ifPresent(slots::add);
			}
		});

		slots.sort((a, b) -> a.kind != b.kind ? a.kind.compareTo(b.kind) : Integer.compare(a.index, b.index));
		return new Loadout(file, key(character.id()), InventoryRules.characterName(character)
			, InventoryRules.enumName(character, "CharacterStats", "CharacterClass"), slots);
	}

	private static IOException notALoadout (final File file) {
		return new IOException(file.getName() + " is not a loadout: it holds no character's gear.");
	}

	private static Optional<Slot> slot (
		final SaveModel packets, final Kind kind, final int index, final String guid
		, final String baseItem, final int stack) {

		if (guid.isEmpty()) {
			return Optional.empty();
		}

		final Optional<SaveObject> item = packets.object(guid);
		if (!item.isPresent()) {
			return Optional.empty();
		}

		final String prefab = InventoryRules.prefabName(item.get());
		final String bound = InventoryRules.boundTo(item.get()).orElse("");

		return Optional.of(new Slot(kind, index, key(guid), prefab
			, baseItem == null || baseItem.isEmpty() ? null : baseItem, stack, key(bound)));
	}

	// --------------------------------------------------------------- planning

	/** What putting this on {@code targetId} would do, slot by slot. */
	public Plan plan (final List<Property> packets, final String targetId) {
		return plan(SaveModel.of(packets), targetId);
	}

	private Plan plan (final SaveModel save, final String targetId) {
		final SaveObject wearer = save.object(targetId)
			.orElseThrow(() -> new IllegalArgumentException("There is no such character in this save."));

		final String id = key(wearer.id());
		final boolean player = wearer.isPlayer();
		final String race = InventoryRules.enumName(wearer, "CharacterStats", "CharacterRace");
		final String characterClass = InventoryRules.enumName(wearer, "CharacterStats", "CharacterClass");
		final int weaponSets = InventoryRules.maxWeaponSets(wearer);
		final int quickSlots = InventoryRules.maxQuickSlots(wearer);

		final List<String> worn = guidsLower(wearer, "Equipment", "EquipmentSetSerialized");
		final List<String> held = guidsLower(wearer, "Equipment", "WeaponSetsSerialized");
		final Map<Integer, String> quick = quickTiles(wearer);

		final List<Fit> fits = new ArrayList<>();
		for (final Slot slot : slots) {
			String reason = slotReason(slot, player, race, characterClass, worn.size(), weaponSets
				, held.size(), quickSlots);

			if (reason == null) {
				reason = InventoryRules.classRefusal(slot.prefab, characterClass);
			}

			// The main character and every companion have the same ID in every
			// playthrough, so the owner is named as this save knows them.
			if (reason == null && !slot.boundTo.isEmpty() && !slot.boundTo.equals(id)) {
				reason = "soulbound to " + save.object(slot.boundTo)
					.map(InventoryRules::characterName)
					.orElse(slot.boundTo.equals(this.characterId) ? characterName : "someone else");
			}

			String replaces = null;
			if (reason == null) {
				final String occupant = slot.kind == Kind.WORN ? worn.get(slot.index)
					: slot.kind == Kind.WEAPON ? held.get(slot.index)
					: quick.getOrDefault(slot.index, "");
				replaces = occupant.isEmpty() ? null : occupant;
			}

			fits.add(new Fit(slot, reason, replaces));
		}

		return new Plan(fits, clearedHands(fits, held));
	}

	private static String slotReason (
		final Slot slot, final boolean player, final String race, final String characterClass
		, final int wornSize, final int weaponSets, final int heldSize, final int quickSlots) {

		switch (slot.kind) {
			case WORN:
				return InventoryRules.wornSlotRefusal(player, race, characterClass, slot.index, wornSize);

			case WEAPON:
				if (slot.index / 2 >= weaponSets || slot.index >= heldSize) {
					return "weapon set " + EquipmentSlots.weaponSetRoman(slot.index / 2) + " is locked";
				}
				return null;

			default:
				if (slot.index >= quickSlots) {
					return "quick slot " + (slot.index + 1) + " is locked";
				}
				return null;
		}
	}

	/**
	 * A weapon set goes on whole: any hand the loadout leaves empty comes off
	 * to the stash so a two-hander never ends up beside someone else's shield.
	 */
	private static List<String> clearedHands (final List<Fit> fits, final List<String> held) {
		final List<String> cleared = new ArrayList<>();
		for (int set = 0; set * 2 + 1 < held.size(); set++) {
			final boolean[] filled = new boolean[2];
			boolean goesOn = false;
			for (final Fit fit : fits) {
				if (fit.slot.kind == Kind.WEAPON && fit.slot.index / 2 == set && fit.reason == null) {
					filled[fit.slot.index % 2] = true;
					goesOn = true;
				}
			}

			for (int hand = 0; goesOn && hand < 2; hand++) {
				if (!filled[hand] && !held.get(set * 2 + hand).isEmpty()) {
					cleared.add(held.get(set * 2 + hand));
				}
			}
		}

		return cleared;
	}

	// ----------------------------------------------------------- putting it on

	/**
	 * Puts on {@code targetId} every item {@link #plan} says can go, as copies:
	 * in through the stash, then on, with whatever they replace left in the
	 * stash. Deserializes {@code MobileObjects.save} only once.
	 *
	 * @return what stopped it, in words, or nothing when it went on
	 */
	public Optional<String> putOn (final File saveDirectory, final String targetId) throws IOException {
		final DeserializedPackets world = worldOf(saveDirectory);
		final SaveModel save = SaveModel.of(world);
		final Plan plan = plan(save, targetId);
		if (plan.fitting() == 0) {
			return Optional.of("None of this loadout can go on that character.");
		}

		final Optional<SaveObject> player = save.player();
		if (!player.isPresent()) {
			return Optional.of("This save has no main character, so no stash to put things in.");
		}

		final String stashHolder = player.get().id();
		final SaveObject wearer = save.object(targetId).get();
		final String target = wearer.id();

		// The items come from the file afresh each time: what goes on is a
		// copy, and two calls must not hand the save the same objects twice.
		final SaveModel fromFile = SaveModel.of(new PacketDeserializer(file).deserialize()
			.orElseThrow(() -> notALoadout(file)));

		final List<InventoryManager.Change> carryIn = new ArrayList<>();
		final List<InventoryManager.Change> takeOff = new ArrayList<>();
		final List<InventoryManager.Change> putOn = new ArrayList<>();

		for (final Fit fit : plan.fits) {
			if (fit.reason != null) {
				continue;
			}

			final Slot slot = fit.slot;
			final String fresh = UUID.randomUUID().toString();
			final Property copy = copyOf(fromFile, slot.guid, fresh)
				.orElseThrow(() -> new IOException(file.getName() + " has lost one of its items."));

			final InventoryManager.Change in = new InventoryManager.Change(
				stashHolder, STASH, fresh, slot.stack, stashHolder, STASH, -1);
			in.carried = copy;
			in.newItemPath = slot.baseItem;
			carryIn.add(in);

			switch (slot.kind) {
				case WORN:
					putOn.add(InventoryManager.Change.equip(stashHolder, STASH, fresh, target, slot.index));
					break;

				case WEAPON:
					putOn.add(InventoryManager.Change.equipWeapon(stashHolder, STASH, fresh, target, slot.index));
					break;

				default:
					// A quick slot takes no swap: what is there goes first.
					if (fit.replaces != null) {
						takeOff.add(new InventoryManager.Change(target, QUICK, fit.replaces
							, stackOn(wearer, fit.replaces), stashHolder, STASH, -1));
					}

					putOn.add(new InventoryManager.Change(
						stashHolder, STASH, fresh, slot.stack, target, QUICK, slot.index));
			}
		}

		final List<String> held = guidsLower(wearer, "Equipment", "WeaponSetsSerialized");
		for (final String cleared : plan.cleared) {
			takeOff.add(InventoryManager.Change.unequipWeapon(
				target, held.indexOf(cleared), cleared, stashHolder, STASH, -1));
		}

		final List<InventoryManager.Change> changes = new ArrayList<>(carryIn);
		changes.addAll(takeOff);
		changes.addAll(putOn);

		final InventoryManager manager = new InventoryManager(saveDirectory);
		if (manager.apply(world, new File(saveDirectory, WORLD), changes)) {
			logger.info("Put %d of %s's items on %s.%n", plan.fitting(), characterName, target);
			return Optional.empty();
		}

		return Optional.of(manager.problem()
			.orElse("The loadout could not be put on. Details are in eternity.log; Settings shows where it is."));
	}

	/**
	 * One of the file's items as a new object: its ID rewritten wherever the
	 * object names it, and references to spawned mod abilities / summons cleared.
	 */
	private static Optional<Property> copyOf (final SaveModel fromFile, final String guid, final String fresh) {
		final Optional<SaveObject> item = fromFile.object(guid);
		if (!item.isPresent()) {
			return Optional.empty();
		}

		final Map<String, UUID> remap = new HashMap<>();
		remap.put(guid, UUID.fromString(fresh));
		GuidRemap.rewrite(Collections.singletonList(item.get().property()), remap);

		// Equippable, Weapon, Shield and the rest each name their mod
		// abilities, and a Summon its creatures.
		for (final Component component : item.get().components()) {
			component.collection("AbilityModGuids").ifPresent(list -> list.items.clear());
			component.collection("m_summons").ifPresent(list -> list.items.clear());
		}

		return Optional.of(item.get().property());
	}

	// ---------------------------------------------------------------- helpers

	private static DeserializedPackets worldOf (final File saveDirectory) throws IOException {
		final File world = new File(saveDirectory, WORLD);
		if (!world.isFile()) {
			throw new FileNotFoundException(world.getAbsolutePath());
		}

		return new PacketDeserializer(world).deserialize()
			.orElseThrow(() -> new IOException("The save's world state could not be read."));
	}

	private static List<String> guidsLower (
		final SaveObject character, final String component, final String variable) {

		final List<String> raw = character.component(component)
			.flatMap(c -> c.guidList(variable))
			.map(GuidList::guids)
			.orElse(Collections.emptyList());

		final List<String> lowered = new ArrayList<>(raw.size());
		for (final String guid : raw) {
			lowered.add(key(guid));
		}
		return lowered;
	}

	private static Map<Integer, String> quickTiles (final SaveObject character) {
		final Map<Integer, String> tiles = new LinkedHashMap<>();
		character.component(QUICK).flatMap(Component::itemContainer).ifPresent(quick -> {
			for (int i = 0; i < quick.pairedSize(); i++) {
				tiles.put(quick.entry(i).slot().orElse(i), key(quick.guid(i)));
			}
		});
		return tiles;
	}

	private static int stackOn (final SaveObject character, final String guid) {
		return character.component(QUICK).flatMap(Component::itemContainer)
			.map(quick -> {
				final int index = quick.indexOf(guid);
				return index < 0 || index >= quick.pairedSize() ? 1 : quick.entry(index).stackSize();
			})
			.orElse(1);
	}

	private static String key (final String guid) {
		return guid == null ? "" : guid.toLowerCase(Locale.ROOT);
	}
}
