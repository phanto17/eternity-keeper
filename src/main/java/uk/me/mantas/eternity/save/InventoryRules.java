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

import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.GuidList;
import uk.me.mantas.eternity.save.model.ItemContainer;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Game-enforced legality rules and naming lookups shared by {@link InventoryManager}
 * and {@link Loadout}.
 *
 * <p>Every rule checked here mirrors one the game itself enforces before
 * accepting an item transfer or equip: container capacity and stack caps
 * ({@code BaseInventory.CanPutItem}), slot flags and two-handed exclusivity
 * ({@code Equippable.CanUseSlot}, {@code UIInventoryGridItem.ItemTransferValid}),
 * slot availability ({@code Equipment.HasEquipmentSlot},
 * {@code CharacterStats.MaxWeaponSets}, {@code MaxQuickSlots}), class
 * restrictions ({@code Equippable.RestrictedToClass}), and soulbinding
 * ({@code Equippable.WhyCantEquip}).
 */
public final class InventoryRules {
	private static final Logger logger = Logger.getLogger(InventoryRules.class);

	static final int BASE_QUICK_SLOTS = 4;

	// Containers that stack without limit (BaseInventory.InfiniteStacking);
	// everything else holds an item's MaxStackSize at most.
	private static final Set<String> INFINITE_STACKING = Collections.unmodifiableSet(
		new HashSet<>(Arrays.asList("StashInventory", "CraftingInventory")));

	private InventoryRules () {}

	/** An item placed into a character's equipment slot or weapon set during a batch. */
	public static final class Placed {
		public final String wearer;
		public final boolean weaponSet;
		public final int index;
		public final String item;

		public Placed (final String wearer, final boolean weaponSet, final int index, final String item) {
			this.wearer = wearer;
			this.weaponSet = weaponSet;
			this.index = index;
			this.item = item;
		}
	}

	/**
	 * The first game rule the edited save would break, judged on where
	 * everything ended up after a batch of inventory changes.
	 *
	 * <p>Slot flags and stack sizes come from the item catalog; without one
	 * those checks are skipped rather than guessed. Capacity, weapon sets, and
	 * soulbinding are all read from the save itself.
	 */
	public static Optional<String> refusal (
		final SaveModel save
		, final Set<String> touchedContainers
		, final Map<String, Set<String>> touchedItems
		, final List<Placed> placed) {

		final Optional<String> containerProblem = checkContainers(save, touchedContainers, touchedItems);
		if (containerProblem.isPresent()) {
			return containerProblem;
		}

		return checkPlaced(save, placed);
	}

	private static Optional<String> checkContainers (
		final SaveModel save
		, final Set<String> touchedContainers
		, final Map<String, Set<String>> touchedItems) {

		for (final String key : touchedContainers) {
			final String[] parts = key.split("\\|", 2);
			final Optional<SaveObject> owner = save.object(parts[0]);
			if (!owner.isPresent()) {
				continue;
			}

			final Optional<ItemContainer> container = container(owner.get(), parts[1]);
			if (!container.isPresent()) {
				continue;
			}

			final Optional<Integer> maxItems = container.get().maxItems();
			if (maxItems.isPresent() && container.get().size() > maxItems.get()) {
				return Optional.of(String.format(
					"%s would hold %d items, but there is room for %d."
					, containerName(owner.get(), parts[1])
					, container.get().size(), maxItems.get()));
			}

			if (INFINITE_STACKING.contains(parts[1])) {
				continue;
			}

			for (final String item : touchedItems.getOrDefault(key, Collections.emptySet())) {
				final int index = container.get().indexOf(item);
				if (index < 0 || index >= container.get().size()) {
					continue;
				}

				final int stack = container.get().entry(index).stackSize();
				final Optional<ItemCatalog.Entry> entry = catalogEntryOf(save, item);
				if (entry.isPresent() && stack > entry.get().maxStack) {
					return Optional.of(String.format(
						"%s stacks to %d, so a stack of %d only fits in the stash."
						, itemName(save, item), entry.get().maxStack, stack));
				}
			}
		}

		return Optional.empty();
	}

	private static Optional<String> checkPlaced (final SaveModel save, final List<Placed> placed) {
		for (final Placed put : placed) {
			final Optional<SaveObject> wearer = save.object(put.wearer);
			if (!wearer.isPresent()) {
				continue;
			}

			final Optional<GuidList> slots = equipment(wearer.get(), put.weaponSet);

			// Something later in the same batch may have taken it out again.
			if (!slots.isPresent() || put.index >= slots.get().size()
				|| !put.item.equalsIgnoreCase(slots.get().get(put.index))) {

				continue;
			}

			final String name = itemName(save, put.item);
			final Optional<String> bound = boundTo(save, put.item);
			if (bound.isPresent() && !bound.get().equalsIgnoreCase(put.wearer)) {
				return Optional.of(String.format("%s is soulbound to %s."
					, name, save.object(bound.get())
						.map(InventoryRules::characterName).orElse("someone else")));
			}

			final Optional<ItemCatalog.Entry> entry = catalogEntryOf(save, put.item);

			if (!put.weaponSet) {
				final String flag = EquipmentSlots.flag(put.index);

				if (entry.isPresent() && !flag.isEmpty() && !entry.get().slots.contains(flag)) {
					return Optional.of(name + " cannot be worn in that slot.");
				}

				continue;
			}

			final Optional<String> weaponProblem = checkWeaponSlot(
				save, wearer.get(), slots.get(), put.index, name, entry);
			if (weaponProblem.isPresent()) {
				return weaponProblem;
			}
		}

		return Optional.empty();
	}

	private static Optional<String> checkWeaponSlot (
		final SaveModel save
		, final SaveObject wearer
		, final GuidList slots
		, final int index
		, final String name
		, final Optional<ItemCatalog.Entry> entry) {

		final int set = index / 2;
		final int usable = maxWeaponSets(wearer);
		if (set >= usable) {
			return Optional.of(String.format("%s has not unlocked weapon set %s."
				, characterName(wearer), EquipmentSlots.weaponSetRoman(set)));
		}

		final boolean offHand = index % 2 == 1;
		if (entry.isPresent()) {
			final List<String> flags = entry.get().slots;
			if (offHand && flags.contains("BothPrimaryAndSecondarySlot")) {
				return Optional.of(name + " takes both hands, so it only goes in the main hand.");
			}

			if (offHand && !flags.contains("SecondaryWeaponSlot")) {
				return Optional.of(name + " cannot go in the off-hand.");
			}

			if (!offHand && !flags.contains("PrimaryWeaponSlot")) {
				return Optional.of(name + " cannot go in the main hand.");
			}
		}

		final int partnerIndex = index ^ 1;
		final String partner = partnerIndex < slots.size() ? slots.get(partnerIndex) : "";
		if (!partner.isEmpty()) {
			final Optional<String> twoHander = isTwoHanded(entry)
				? Optional.of(name)
				: (isTwoHanded(catalogEntryOf(save, partner))
					? Optional.of(itemName(save, partner)) : Optional.empty());

			if (twoHander.isPresent()) {
				return Optional.of(
					"Two-handed weapon requires two slots: " + twoHander.get()
					+ " has to be alone in its weapon set.");
			}
		}

		return Optional.empty();
	}

	/**
	 * {@code Equipment.HasEquipmentSlot}: why a character does not have a given
	 * worn equipment slot, or {@code null} if they can wear items in it.
	 */
	public static String wornSlotRefusal (
		final boolean isPlayer
		, final String race
		, final String characterClass
		, final int slotIndex
		, final int wornSize) {

		if (slotIndex == EquipmentSlots.HEAD && "Godlike".equals(race)) {
			return "no head slot (godlike)";
		}
		if (slotIndex == EquipmentSlots.GRIMOIRE && !"Wizard".equals(characterClass)) {
			return "only wizards have a grimoire slot";
		}
		if (slotIndex == EquipmentSlots.PET && !isPlayer) {
			return "only the main character has a pet slot";
		}
		if (slotIndex >= wornSize) {
			return "no such slot";
		}
		if (slotIndex == EquipmentSlots.CAPE) {
			return "the game no longer uses the cape slot";
		}

		return null;
	}

	/** {@code Equippable.RestrictedToClass}, from the item catalog; {@code null} when allowed. */
	public static String classRefusal (final String prefab, final String characterClass) {
		final List<String> classes = ItemCatalog.getInstance().lookup(prefab)
			.map(entry -> entry.classes)
			.orElse(Collections.emptyList());

		if (classes.isEmpty() || classes.contains(characterClass)) {
			return null;
		}

		final List<String> plural = new ArrayList<>();
		classes.forEach(name -> plural.add(name.toLowerCase(Locale.ROOT) + "s"));
		final String list = plural.size() == 1 ? plural.get(0)
			: String.join(", ", plural.subList(0, plural.size() - 1)) + " and " + plural.get(plural.size() - 1);
		return "for " + list + " only";
	}

	public static int maxWeaponSets (final SaveObject character) {
		return EquipmentSlots.BASE_WEAPON_SETS + intStat(character, "BonusWeaponSets");
	}

	public static int maxQuickSlots (final SaveObject character) {
		return BASE_QUICK_SLOTS + intStat(character, "BonusQuickSlots");
	}

	static boolean isTwoHanded (final Optional<ItemCatalog.Entry> entry) {
		return entry.isPresent() && entry.get().slots.contains("BothPrimaryAndSecondarySlot");
	}

	static String prefabName (final SaveObject item) {
		return item.name() == null ? "" : item.name().replace("(Clone)", "").trim();
	}

	static String prefabName (final SaveModel save, final String itemGuid) {
		return save.object(itemGuid).map(InventoryRules::prefabName).orElse("");
	}

	static Optional<ItemCatalog.Entry> catalogEntryOf (final SaveModel save, final String itemGuid) {
		final String prefab = prefabName(save, itemGuid);
		return prefab.isEmpty() ? Optional.empty() : ItemCatalog.getInstance().lookup(prefab);
	}

	static String itemName (final SaveModel save, final String itemGuid) {
		final Optional<ItemCatalog.Entry> entry = catalogEntryOf(save, itemGuid);
		if (entry.isPresent() && !entry.get().name.isEmpty()) {
			return entry.get().name;
		}

		final String prefab = prefabName(save, itemGuid);
		return prefab.isEmpty() ? "That item" : prefab.replace('_', ' ');
	}

	/**
	 * Who an item is soulbound to: {@code EquipmentSoulbind.BoundGuid} on the
	 * item's own object, which is the owner's ObjectID. Empty for an item that
	 * is not soulbound, or not yet.
	 */
	public static Optional<String> boundTo (final SaveObject item) {
		return item.component("EquipmentSoulbind")
			.flatMap(c -> c.get("BoundGuid"))
			.map(String::valueOf)
			.filter(guid -> !EquipmentSlots.isEmptyGuid(guid));
	}

	public static Optional<String> boundTo (final SaveModel save, final String itemGuid) {
		return save.object(itemGuid).flatMap(InventoryRules::boundTo);
	}

	static int intStat (final SaveObject character, final String stat) {
		return character.component("CharacterStats")
			.flatMap(c -> c.getInt(stat))
			.orElse(0);
	}

	static String enumName (final SaveObject character, final String component, final String variable) {
		return character.component(component)
			.flatMap(c -> c.get(variable))
			.map(value -> value instanceof Enum ? ((Enum<?>) value).name() : value.toString())
			.orElse("");
	}

	/**
	 * What the user calls a character: the name the save gives them (the
	 * player's own, or a companion's in the save's language), then the
	 * registry's, then the one inside the object name.
	 */
	public static String characterName (final SaveObject character) {
		final Optional<String> override = character.component("CharacterStats")
			.flatMap(c -> c.get("OverrideName"))
			.map(value -> value == null ? "" : value.toString().trim())
			.filter(name -> !name.isEmpty());

		if (override.isPresent()) {
			return override.get();
		}

		final String objectName = character.name();
		final Optional<String> companionName = CompanionRegistry.displayNameFor(objectName, "");
		if (companionName.isPresent()) {
			return companionName.get();
		}

		final String inside = EKUtils.extractCharacterName(objectName);
		return inside.isEmpty() ? "That character" : inside.replace('_', ' ');
	}

	static String containerName (final SaveObject owner, final String component) {
		final String who = characterName(owner);
		switch (component) {
			case "StashInventory":    return "The stash";
			case "QuickbarInventory": return who + "'s quick slots";
			case "CraftingInventory": return "The crafting bag";
			case "QuestInventory":    return "The quest bag";
			default:                  return who + "'s pack";
		}
	}

	static Optional<ItemContainer> container (final SaveObject owner, final String component) {
		return owner.component(component).flatMap(Component::itemContainer);
	}

	/** The worn equipment's slots, or the weapon sets'. */
	static Optional<GuidList> equipment (final SaveObject wearer, final boolean weaponSet) {
		return wearer.component(InventoryManager.EQUIPMENT)
			.flatMap(c -> c.guidList(weaponSet ? "WeaponSetsSerialized" : "EquipmentSetSerialized"));
	}

	/**
	 * An item's prefab path, rebuilt from its own object plus the catalog.
	 * A save records something like
	 * {@code Assets/Data/Prefabs/Items/Rings/Ring_PREORDER_Gauns_Pledge.prefab},
	 * and the object's ObjectName gives the exact-case file name. Only that
	 * file name actually matters — {@code GameResources.LoadPrefab} throws the
	 * directory away and lowercases the rest — but keeping the real directory
	 * makes edited saves look like the game wrote them.
	 */
	static Optional<String> prefabPathOf (final SaveModel save, final String itemGuid) {
		final Optional<SaveObject> item = save.object(itemGuid).filter(object -> object.name() != null);
		if (!item.isPresent()) {
			logger.error("No packet for item '%s'; cannot rebuild its prefab path.%n", itemGuid);
			return Optional.empty();
		}

		final String prefab = prefabName(item.get());
		final Optional<ItemCatalog.Entry> entry = ItemCatalog.getInstance().lookup(prefab);

		final String directory = entry
			.map(e -> e.path)
			.filter(p -> !p.isEmpty() && p.lastIndexOf('/') > 0)
			.map(p -> p.substring(0, p.lastIndexOf('/') + 1))
			.orElse("Assets/Data/Prefabs/Items/");

		return Optional.of(directory + prefab + ".prefab");
	}
}
