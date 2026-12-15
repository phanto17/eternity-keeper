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
import uk.me.mantas.eternity.save.model.ItemContainer;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.Property;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Edits the inventories carried by individual party members.
 *
 * <p>Every character owns their own 16-slot pack — the player's is a
 * {@code PlayerInventory}, a companion's a plain {@code Inventory} — plus a
 * four-slot {@code QuickbarInventory}. Only the {@code StashInventory} (and the
 * quest/crafting bags) is party-wide, and it hangs off the player alone. A
 * container is therefore addressed by the pair (owning character, component).
 *
 * <p>Each {@code InventoryItem} entry in a container's {@code ItemList} has a
 * same-index counterpart UUID in its {@code SerializedItemList}, and that UUID
 * is ALSO the ObjectID of a standalone top-level packet elsewhere in the save,
 * parented to the owning character — so removing an item means deleting all
 * three in sync, not just unlinking it from the list (the same "purge, don't
 * orphan" lesson as {@link Resurrector}), and moving one between characters
 * has to re-point that packet's {@code Parent} at its new owner.
 *
 * <p>Equip/unequip/swap mechanics live in {@link EquipmentMutator}; game-rule
 * validation lives in {@link InventoryRules}.
 */
public class InventoryManager {
	private static final Logger logger = Logger.getLogger(InventoryManager.class);

	private final File saveDirectory;
	private String problem = null;

	/** The tile an item asked to land on, honoured once everything has moved. */
	private static final class Requested {
		final String character;
		final String component;
		final String item;
		final int slot;

		Requested (final String character, final String component, final String item, final int slot) {
			this.character = character;
			this.component = component;
			this.item = item;
			this.slot = slot;
		}
	}

	/**
	 * Per-run tracking of what one {@link #apply} touched, so rules are
	 * checked against the end state rather than intermediate steps (e.g.
	 * parking an item in a pack between two slots, or trading between full
	 * packs one move at a time).
	 */
	static final class ApplyBatch {
		final Set<String> touchedContainers = new LinkedHashSet<>();
		final Map<String, Set<String>> touchedItems = new HashMap<>();
		final List<InventoryRules.Placed> placed = new ArrayList<>();
		final List<Requested> requested = new ArrayList<>();

		void touch (final String character, final String component, final String item) {
			final String key = character.toLowerCase() + "|" + component;
			touchedContainers.add(key);
			touchedItems.computeIfAbsent(key, k -> new HashSet<>()).add(item.toLowerCase());
		}

		void request (final String character, final String component, final String item, final int slot) {
			if (slot >= 0) {
				requested.add(new Requested(character, component, item, slot));
			}
		}

		void recordPlaced (final String wearer, final boolean weaponSet, final int index, final String item) {
			placed.add(new InventoryRules.Placed(wearer, weaponSet, index, item));
		}
	}

	public InventoryManager (final File saveDirectory) {
		this.saveDirectory = saveDirectory;
	}

	/** Why the last {@link #apply} refused, in words the user can act on. */
	public Optional<String> problem () {
		return Optional.ofNullable(problem);
	}

	/** The equipment component's fixed slot array, addressed by index. */
	public static final String EQUIPMENT = "Equipment";

	/** One item's desired final state, relative to where it is now. */
	public static final class Change {
		public final String character;       // ObjectID of the current owner
		public final String component;       // container the item is in now
		public final String itemGuid;
		public final int stackSize;          // <= 0 means remove, whatever else is set
		public final String destCharacter;   // ObjectID of the final owner
		public final String destComponent;   // final container
		public final int destSlot;           // uiSlot to land on; < 0 picks the first free one
		public final int fromEquipmentSlot;  // equipment index the item starts in, else -1
		public final int toEquipmentSlot;    // equipment index it ends up in, else -1
		/** Indexes WeaponSetsSerialized rather than EquipmentSetSerialized. */
		public boolean weaponSet = false;
		/** Set only when adding a brand new item from the catalog. */
		public String newItemPrefab = null;
		public String newItemPath = null;
		/**
		 * Set only when bringing in an item whole, with every component it
		 * has -- a loadout's copy. Its ID must already be {@link #itemGuid};
		 * its parent and area become its new holder's. {@link #newItemPath},
		 * when set, is its inventory entry's prefab path.
		 */
		public Property carried = null;

		public Change (
			final String character
			, final String component
			, final String itemGuid
			, final int stackSize
			, final String destCharacter
			, final String destComponent
			, final int destSlot) {

			this(character, component, itemGuid, stackSize, destCharacter, destComponent
				, destSlot, -1, -1);
		}

		public Change (
			final String character
			, final String component
			, final String itemGuid
			, final int stackSize
			, final String destCharacter
			, final String destComponent
			, final int destSlot
			, final int fromEquipmentSlot
			, final int toEquipmentSlot) {

			this.character = character;
			this.component = component;
			this.itemGuid = itemGuid;
			this.stackSize = stackSize;
			this.destCharacter = destCharacter;
			this.destComponent = destComponent;
			this.destSlot = destSlot;
			this.fromEquipmentSlot = fromEquipmentSlot;
			this.toEquipmentSlot = toEquipmentSlot;
		}

		/** Convenience for edits that stay inside one container. */
		public Change (
			final String character
			, final String component
			, final String itemGuid
			, final int stackSize) {

			this(character, component, itemGuid, stackSize, character, component, -1);
		}

		/** Move an item out of a pack and onto a character's equipment slot. */
		public static Change equip (
			final String character
			, final String component
			, final String itemGuid
			, final String destCharacter
			, final int equipmentSlot) {

			return new Change(character, component, itemGuid, 1, destCharacter
				, EQUIPMENT, -1, -1, equipmentSlot);
		}

		/** Put an item into one of the four weapon sets (index 0..7). */
		public static Change equipWeapon (
			final String character
			, final String component
			, final String itemGuid
			, final String destCharacter
			, final int weaponSlot) {

			final Change change = new Change(character, component, itemGuid, 1
				, destCharacter, EQUIPMENT, -1, -1, weaponSlot);

			change.weaponSet = true;
			return change;
		}

		/** Take a weapon out of a set and drop it into a pack. */
		public static Change unequipWeapon (
			final String character
			, final int weaponSlot
			, final String itemGuid
			, final String destCharacter
			, final String destComponent
			, final int destSlot) {

			final Change change = new Change(character, EQUIPMENT, itemGuid, 1
				, destCharacter, destComponent, destSlot, weaponSlot, -1);

			change.weaponSet = true;
			return change;
		}

		/** Take a worn item off and drop it into a pack. */
		public static Change unequip (
			final String character
			, final int equipmentSlot
			, final String itemGuid
			, final String destCharacter
			, final String destComponent
			, final int destSlot) {

			return new Change(character, EQUIPMENT, itemGuid, 1, destCharacter
				, destComponent, destSlot, equipmentSlot, -1);
		}

		boolean isMove () {
			return !character.equalsIgnoreCase(destCharacter)
				|| !component.equals(destComponent);
		}
	}

	public boolean apply (final List<Change> changes) throws IOException {
		problem = null;

		final File mobileObjects = new File(saveDirectory, "MobileObjects.save");
		final Optional<DeserializedPackets> deserializedOpt =
			new PacketDeserializer(mobileObjects).deserialize();

		if (!deserializedOpt.isPresent()) {
			logger.error("Unable to deserialize MobileObjects.save.%n");
			return false;
		}

		return apply(deserializedOpt.get(), mobileObjects, changes);
	}

	/**
	 * Applies {@code changes} directly against an already-deserialized
	 * {@code MobileObjects.save}, avoiding redundant deserialization when a
	 * caller such as {@link Loadout} already read the world state.
	 */
	boolean apply (
		final DeserializedPackets deserialized
		, final File mobileObjects
		, final List<Change> changes) throws IOException {

		problem = null;
		final ApplyBatch batch = new ApplyBatch();
		final SaveModel save = SaveModel.of(deserialized);

		for (final Change change : changes) {
			if (!applyOne(save, change, batch)) {
				return false;
			}
		}

		settleSlots(save, batch);

		final Optional<String> refusal = InventoryRules.refusal(
			save, batch.touchedContainers, batch.touchedItems, batch.placed);
		if (refusal.isPresent()) {
			problem = refusal.get();
			logger.error("Refused: %s%n", problem);
			return false;
		}

		deserialized.replace(mobileObjects);
		return true;
	}

	private boolean applyOne (
		final SaveModel save, final Change change, final ApplyBatch batch)
		throws WriteRefusedException {

		final Optional<SaveObject> owner = save.object(change.character);
		if (!owner.isPresent()) {
			logger.error("No character '%s' in target save.%n", change.character);
			return false;
		}

		if (change.carried != null) {
			return addCarriedItem(save, owner.get(), change, batch);
		}

		if (change.newItemPrefab != null) {
			return addNewItem(save, owner.get(), change, batch);
		}

		if (change.toEquipmentSlot >= 0 || change.fromEquipmentSlot >= 0) {
			return EquipmentMutator.apply(save, change, batch);
		}

		return applyContainerChange(save, owner.get(), change, batch);
	}

	private boolean applyContainerChange (
		final SaveModel save, final SaveObject owner, final Change change, final ApplyBatch batch)
		throws WriteRefusedException {

		final Optional<ItemContainer> container = InventoryRules.container(owner, change.component);
		if (!container.isPresent()) {
			logger.error("Component '%s' has no ItemList/SerializedItemList.%n", change.component);
			return false;
		}

		final int index = container.get().indexOf(change.itemGuid);
		if (index < 0) {
			logger.error("Item '%s' not found in '%s'.%n", change.itemGuid, change.component);
			return false;
		}

		if (change.stackSize <= 0) {
			if (!save.object(change.itemGuid).isPresent()) {
				logger.error("Item '%s' had no standalone packet to remove.%n", change.itemGuid);
				return false;
			}

			container.get().remove(index);
			save.removeUnlisted(Collections.singleton(change.itemGuid));
			return true;
		}

		if (!change.isMove()) {
			final ItemContainer.Entry item = container.get().entry(index);
			item.setStackSize(change.stackSize);

			batch.touch(change.character, change.component, change.itemGuid);
			batch.request(change.character, change.component, change.itemGuid, change.destSlot);

			if (change.destSlot >= 0) {
				item.setSlot(container.get().freeSlot(change.destSlot, index));
			}

			return true;
		}

		final Optional<SaveObject> destOwner = save.object(change.destCharacter);
		if (!destOwner.isPresent()) {
			logger.error("No destination character '%s'.%n", change.destCharacter);
			return false;
		}

		final Optional<ItemContainer> destination =
			InventoryRules.container(destOwner.get(), change.destComponent);
		if (!destination.isPresent() || !destination.get().maxItems().isPresent()) {
			logger.error("Destination component '%s' not found.%n", change.destComponent);
			return false;
		}

		batch.touch(change.destCharacter, change.destComponent, change.itemGuid);
		batch.request(change.destCharacter, change.destComponent, change.itemGuid, change.destSlot);

		final ItemContainer.Entry item = container.get().moveTo(destination.get(), index, save);
		item.setStackSize(change.stackSize);
		item.setSlot(destination.get().freeSlot(change.destSlot, -1));
		return true;
	}

	/**
	 * Settles each item's requested tile once all moves in the batch have run,
	 * and pulls any item temporarily parked past a container's last tile back inside.
	 */
	private static void settleSlots (final SaveModel save, final ApplyBatch batch)
		throws WriteRefusedException {

		for (final Requested want : batch.requested) {
			final Optional<ItemContainer> container = save.object(want.character)
				.flatMap(owner -> InventoryRules.container(owner, want.component));

			if (!container.isPresent()) {
				continue;
			}

			final int index = container.get().indexOf(want.item);
			if (index < 0) {
				continue;
			}

			if (container.get().freeSlot(want.slot, index) == want.slot) {
				container.get().entry(index).setSlot(want.slot);
			}
		}

		for (final String key : batch.touchedContainers) {
			final String[] parts = key.split("\\|", 2);
			final Optional<ItemContainer> container = save.object(parts[0])
				.flatMap(owner -> InventoryRules.container(owner, parts[1]));

			if (!container.isPresent() || !container.get().maxItems().isPresent()) {
				continue;
			}

			final int maxItems = container.get().maxItems().get();
			for (int i = 0; i < container.get().size(); i++) {
				final ItemContainer.Entry item = container.get().entry(i);
				if (item.slot().orElse(0) >= maxItems) {
					item.setSlot(container.get().freeSlot(-1, i));
				}
			}
		}
	}

	/** Creates a brand-new item from a catalog prefab with minimal InstanceID + Persistence components. */
	private static boolean addNewItem (
		final SaveModel save, final SaveObject owner, final Change change, final ApplyBatch batch)
		throws WriteRefusedException {

		final Optional<ItemContainer> container = InventoryRules.container(owner, change.destComponent);
		if (!container.isPresent()) {
			logger.error("Component '%s' has no item lists.%n", change.destComponent);
			return false;
		}

		batch.touch(owner.id(), change.destComponent, change.itemGuid);
		batch.request(owner.id(), change.destComponent, change.itemGuid, change.destSlot);

		final Optional<SaveObject> template = findAnyItem(save);
		if (!template.isPresent()) {
			logger.error("This save has no item packet to model a new one on.%n");
			return false;
		}

		final String guid = change.itemGuid;
		final ItemContainer.Entry entry = ItemContainer.newEntry(save, change.newItemPath
			, container.get().freeSlot(change.destSlot, -1), change.stackSize);

		save.mint(template.get()
			, new SaveModel.Identity(change.newItemPrefab + "(Clone)", guid, UUID.fromString(guid)
				, change.newItemPath, owner.name(), null)
			, (type, component) -> "InstanceID".equals(type) || "Persistence".equals(type)
			, (type, copy) -> {});

		container.get().add(entry, guid);
		return true;
	}

	/** Brings in an item whole (loadout copy with enchantments, soulbinding, grimoire spells). */
	private static boolean addCarriedItem (
		final SaveModel save, final SaveObject owner, final Change change, final ApplyBatch batch)
		throws WriteRefusedException {

		final Optional<ItemContainer> container = InventoryRules.container(owner, change.destComponent);
		final Optional<SaveObject> item = SaveObject.of(change.carried);

		if (!container.isPresent() || !item.isPresent()) {
			logger.error("No room in '%s' for an item brought in whole.%n", change.destComponent);
			return false;
		}

		if (!change.itemGuid.equalsIgnoreCase(item.get().id())) {
			logger.error("An item brought in as '%s' is '%s'.%n", change.itemGuid, item.get().id());
			return false;
		}

		item.get().set("Parent", owner.name());
		item.get().set("LevelName", owner.levelName());

		batch.touch(owner.id(), change.destComponent, change.itemGuid);
		batch.request(owner.id(), change.destComponent, change.itemGuid, change.destSlot);
		save.add(item.get());

		final Optional<String> baseItem = change.newItemPath != null
			? Optional.of(change.newItemPath) : InventoryRules.prefabPathOf(save, change.itemGuid);

		if (!baseItem.isPresent()) {
			return false;
		}

		container.get().add(ItemContainer.newEntry(save, baseItem.get()
			, container.get().freeSlot(change.destSlot, -1), change.stackSize), change.itemGuid);
		return true;
	}

	/** Any item object the game wrote, used purely for its shape. */
	private static Optional<SaveObject> findAnyItem (final SaveModel save) {
		return save.objects().stream()
			.filter(object -> object.get("PrefabResource")
				.map(prefab -> String.valueOf(prefab).toLowerCase().contains("/items/"))
				.orElse(false))
			.filter(object -> !object.components().isEmpty())
			.findFirst();
	}
}
