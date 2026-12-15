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
import uk.me.mantas.eternity.save.model.GuidList;
import uk.me.mantas.eternity.save.model.ItemContainer;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.WriteRefusedException;

import java.util.Optional;

/**
 * Equipping, unequipping, and swapping worn items or weapon sets.
 *
 * <p>Worn gear is referenced only by UUID from the wearer's fixed 11-entry
 * {@code EquipmentSetSerialized} array (or 8-entry {@code WeaponSetsSerialized}
 * array), so putting something on unlinks it from its pack and writes its GUID
 * into slot N — the item's own top-level object never moves, it only gets
 * re-parented if it changed hands. Taking something off manufactures an
 * {@code InventoryItem} entry back into the destination pack.
 */
final class EquipmentMutator {
	private static final Logger logger = Logger.getLogger(EquipmentMutator.class);

	private EquipmentMutator () {}

	static boolean apply (
		final SaveModel save
		, final InventoryManager.Change change
		, final InventoryManager.ApplyBatch batch) throws WriteRefusedException {

		final int slotIndex = change.toEquipmentSlot >= 0
			? change.toEquipmentSlot : change.fromEquipmentSlot;

		if (!change.weaponSet && slotIndex >= EquipmentSlots.COUNT) {
			logger.error("Equipment slot %d is out of range.%n", slotIndex);
			return false;
		}

		final boolean equipping = change.toEquipmentSlot >= 0;
		final String wearerID = equipping ? change.destCharacter : change.character;
		final Optional<SaveObject> wearer = save.object(wearerID);

		if (!wearer.isPresent()) {
			logger.error("No character '%s' to wear the item.%n", wearerID);
			return false;
		}

		final Optional<GuidList> equipment = InventoryRules.equipment(wearer.get(), change.weaponSet);
		if (!equipment.isPresent()) {
			logger.error("Character '%s' has no Equipment component.%n", wearerID);
			return false;
		}

		final GuidList slots = equipment.get();
		if (slotIndex >= slots.size()) {
			logger.error(
				"Equipment only has %d slots; %d requested.%n", slots.size(), slotIndex);
			return false;
		}

		// The pack the item comes from (equip) or goes to (unequip).
		final String packCharacter = equipping ? change.character : change.destCharacter;
		final String packComponent = equipping ? change.component : change.destComponent;
		final Optional<SaveObject> packOwner = save.object(packCharacter);

		if (!packOwner.isPresent()) {
			logger.error("No character '%s' for the pack side.%n", packCharacter);
			return false;
		}

		final Optional<ItemContainer> pack = InventoryRules.container(packOwner.get(), packComponent);
		if (!pack.isPresent()) {
			logger.error("Component '%s' has no item lists.%n", packComponent);
			return false;
		}

		final String occupant = slots.get(slotIndex);

		if (!equipping) {
			return unequip(save, change, batch, slotIndex, slots, occupant
				, packCharacter, packComponent, packOwner.get(), pack.get());
		}

		return equip(save, change, batch, slotIndex, wearerID, wearer.get(), slots, occupant
			, packCharacter, packComponent, packOwner.get(), pack.get());
	}

	private static boolean unequip (
		final SaveModel save
		, final InventoryManager.Change change
		, final InventoryManager.ApplyBatch batch
		, final int slotIndex
		, final GuidList slots
		, final String occupant
		, final String packCharacter
		, final String packComponent
		, final SaveObject packOwner
		, final ItemContainer pack) throws WriteRefusedException {

		if (!change.itemGuid.equalsIgnoreCase(occupant)) {
			logger.error(
				"Slot %d holds '%s', not '%s'.%n", slotIndex, occupant, change.itemGuid);
			return false;
		}

		// A full pack is only a problem if the item is still in it at the
		// end: moving between two slots parks it here on the way.
		batch.touch(packCharacter, packComponent, change.itemGuid);
		batch.request(packCharacter, packComponent, change.itemGuid, change.destSlot);

		final Optional<String> baseItem = InventoryRules.prefabPathOf(save, change.itemGuid);
		if (!baseItem.isPresent()) {
			return false;
		}

		pack.add(ItemContainer.newEntry(
			save, baseItem.get(), pack.freeSlot(change.destSlot, -1), 1), change.itemGuid);
		slots.set(slotIndex, GuidList.EMPTY);

		return change.character.equalsIgnoreCase(change.destCharacter)
			|| reparent(save, change.itemGuid, packOwner);
	}

	private static boolean equip (
		final SaveModel save
		, final InventoryManager.Change change
		, final InventoryManager.ApplyBatch batch
		, final int slotIndex
		, final String wearerID
		, final SaveObject wearer
		, final GuidList slots
		, final String occupant
		, final String packCharacter
		, final String packComponent
		, final SaveObject packOwner
		, final ItemContainer pack) throws WriteRefusedException {

		// Equipping: unlink from the pack, then hand the slot over.
		final int index = pack.indexOf(change.itemGuid);
		if (index < 0) {
			logger.error(
				"Item '%s' not found in '%s'.%n", change.itemGuid, packComponent);
			return false;
		}

		final ItemContainer.Entry displacedEntry = pack.remove(index);
		slots.set(slotIndex, change.itemGuid);
		batch.recordPlaced(wearerID, change.weaponSet, slotIndex, change.itemGuid);

		// Whatever was already worn falls back into the pack. Reusing the
		// entry we just freed keeps this allocation-free and type-exact.
		if (!occupant.isEmpty() && !occupant.equalsIgnoreCase(change.itemGuid)) {
			final Optional<String> baseItem = InventoryRules.prefabPathOf(save, occupant);
			if (!baseItem.isPresent()) {
				return false;
			}

			displacedEntry.setBaseItem(baseItem.get());
			displacedEntry.setStackSize(1);
			displacedEntry.setSlot(pack.freeSlot(-1, -1));
			pack.add(displacedEntry, occupant);
			batch.touch(packCharacter, packComponent, occupant);

			if (!reparent(save, occupant, packOwner)) {
				return false;
			}
		}

		return change.character.equalsIgnoreCase(wearerID)
			|| reparent(save, change.itemGuid, wearer);
	}

	static boolean reparent (
		final SaveModel save, final String itemGuid, final SaveObject newOwner)
		throws WriteRefusedException {

		final Optional<SaveObject> item = save.object(itemGuid);
		if (!item.isPresent()) {
			logger.error("Item '%s' had no standalone packet to reparent.%n", itemGuid);
			return false;
		}

		item.get().set("Parent", newOwner.name());
		return true;
	}
}
