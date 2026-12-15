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
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;

/**
 * Extracts per-character packs, quickbars, worn equipment, weapon sets,
 * party stash, soulbind tags, and deduplicated item icons for
 * {@link SavedGameOpener}.
 */
final class InventoryExtractor {
	private static final Logger logger = Logger.getLogger(InventoryExtractor.class);

	private InventoryExtractor () {}

	static JSONObject extract (
		final List<SaveObject> gameObjects, final Map<String, SaveObject> characters) {

		final JSONObject inventory = new JSONObject();
		final JSONArray charactersJson = new JSONArray();
		final JSONObject icons = new JSONObject();

		// Equipment only stores slot UUIDs, so map each item's GUID back to its
		// own packet name and soulbind target for this open.
		final Map<String, String> itemNamesByID = new HashMap<>();
		final Map<String, String> soulboundTo = new HashMap<>();
		for (final SaveObject object : gameObjects) {
			final String id = object.id();
			if (id != null && object.name() != null) {
				itemNamesByID.put(id.toLowerCase(), object.name());
			}

			if (id != null) {
				InventoryRules.boundTo(object)
					.ifPresent(guid -> soulboundTo.put(id.toLowerCase(), guid));
			}
		}

		inventory.put("characters", charactersJson);
		inventory.put("icons", icons);

		for (final Entry<String, SaveObject> entry : characters.entrySet()) {
			final SaveObject object = entry.getValue();
			final boolean isPlayer = object.name().toLowerCase().startsWith("player_");
			final String packComponent = isPlayer ? "PlayerInventory" : "Inventory";

			// Stored/roster characters carry no inventory components at all.
			if (!object.component(packComponent).isPresent()) {
				continue;
			}

			final JSONObject characterJson = new JSONObject();
			characterJson.put("guid", entry.getKey());
			characterJson.put("objectName", object.name());
			characterJson.put("packComponent", packComponent);
			characterJson.put("isPlayer", isPlayer);

			final String characterClass = CharacterExtractor.characterStat(object, "CharacterClass");
			final String characterRace = CharacterExtractor.characterStat(object, "CharacterRace");
			characterJson.put("characterClass", characterClass);
			characterJson.put("characterRace", characterRace);

			final JSONArray missing = new JSONArray();
			if (!"Wizard".equals(characterClass)) {
				missing.put("Grimoire");
			}
			if ("Godlike".equals(characterRace)) {
				missing.put("Head");
			}
			if (!isPlayer) {
				missing.put("Pet");
			}
			missing.put("Cape");
			characterJson.put("unavailableSlots", missing);

			characterJson.put("maxWeaponSets",
				EquipmentSlots.BASE_WEAPON_SETS + CharacterExtractor.intStat(object, "BonusWeaponSets"));
			characterJson.put("pack",
				inventoryComponentToJSON(object, packComponent, itemNamesByID, soulboundTo, icons));
			characterJson.put("quickbar",
				inventoryComponentToJSON(object, "QuickbarInventory", itemNamesByID, soulboundTo, icons));
			characterJson.put("equipment",
				equipmentToJSON(object, itemNamesByID, soulboundTo, icons));

			if (isPlayer) {
				inventory.put("stash",
					inventoryComponentToJSON(object, "StashInventory", itemNamesByID, soulboundTo, icons));
			}

			charactersJson.put(characterJson);
		}

		return inventory;
	}

	static List<String> guidStrings (final CollectionProperty list) {
		final List<String> guids = new ArrayList<>();
		if (list == null) {
			return guids;
		}

		for (final Property item : list.items) {
			final Object value = item instanceof SimpleProperty ? ((SimpleProperty) item).value : null;
			guids.add(value == null ? "" : value.toString());
		}

		return guids;
	}

	/**
	 * Fallback display name when the item catalog does not know a prefab path:
	 * {@code "Rings/Ring_PREORDER_Gauns_Pledge.prefab"} -> {@code "Ring PREORDER Gauns Pledge"}.
	 */
	static String prettifyItemName (final String baseItem) {
		if (baseItem == null || baseItem.isEmpty()) {
			return "(unknown item)";
		}

		final String fileName = baseItem.substring(baseItem.lastIndexOf('/') + 1);
		final String withoutExtension = fileName.endsWith(".prefab")
			? fileName.substring(0, fileName.length() - ".prefab".length())
			: fileName;

		return withoutExtension.replace('_', ' ').trim();
	}

	private static JSONObject equipmentToJSON (
		final SaveObject object
		, final Map<String, String> itemNamesByID
		, final Map<String, String> soulboundTo
		, final JSONObject icons) {

		final JSONObject json = new JSONObject();
		final JSONArray slots = new JSONArray();
		final JSONArray weaponSets = new JSONArray();
		json.put("slots", slots);
		json.put("weaponSets", weaponSets);
		json.put("selectedSet", 0);

		final Optional<Component> equipment = object.component("Equipment");
		if (!equipment.isPresent()) {
			return json;
		}

		final List<String> equipped = guidStrings(
			equipment.get().collection("EquipmentSetSerialized").orElse(null));

		for (int i = 0; i < EquipmentSlots.COUNT; i++) {
			final JSONObject slot = new JSONObject();
			slot.put("slot", EquipmentSlots.key(i));
			slot.put("flag", EquipmentSlots.flag(i));
			slot.put("index", i);
			slot.put("item", i < equipped.size()
				? equippedItemToJSON(equipped.get(i), itemNamesByID, soulboundTo, icons)
				: JSONObject.NULL);

			slots.put(slot);
		}

		final List<String> weapons = guidStrings(
			equipment.get().collection("WeaponSetsSerialized").orElse(null));

		for (int i = 0; i + 1 < weapons.size(); i += 2) {
			final JSONObject set = new JSONObject();
			set.put("index", i / 2);
			set.put("primary", equippedItemToJSON(weapons.get(i), itemNamesByID, soulboundTo, icons));
			set.put("secondary", equippedItemToJSON(weapons.get(i + 1), itemNamesByID, soulboundTo, icons));
			weaponSets.put(set);
		}

		equipment.get().getInt("SelectedWeaponSetSerialized")
			.ifPresent(selected -> json.put("selectedSet", selected));

		return json;
	}

	private static Object equippedItemToJSON (
		final String guid
		, final Map<String, String> itemNamesByID
		, final Map<String, String> soulboundTo
		, final JSONObject icons) {

		if (EquipmentSlots.isEmptyGuid(guid)) {
			return JSONObject.NULL;
		}

		final String objectName = itemNamesByID.get(guid.toLowerCase());
		if (objectName == null) {
			return JSONObject.NULL;
		}

		final String prefabName = objectName.replace("(Clone)", "").trim();
		final JSONObject json = new JSONObject();
		json.put("guid", guid);
		json.put("baseItem", prefabName);
		json.put("stackSize", 1);
		json.put("uiSlot", -1);
		decorateWithCatalog(json, prefabName, soulboundTo, icons);

		return json;
	}

	private static JSONObject inventoryComponentToJSON (
		final SaveObject ownerObject
		, final String component
		, final Map<String, String> itemNamesByID
		, final Map<String, String> soulboundTo
		, final JSONObject icons) {

		final JSONObject json = new JSONObject();
		final JSONArray items = new JSONArray();
		json.put("component", component);
		json.put("items", items);
		json.put("maxItems", 0);

		final Optional<Component> inventoryComponent = ownerObject.component(component);
		if (!inventoryComponent.isPresent()) {
			return json;
		}

		inventoryComponent.get().getInt("MaxItems")
			.ifPresent(max -> json.put("maxItems", max));

		final Optional<CollectionProperty> itemList = inventoryComponent.get().collection("ItemList");
		final Optional<CollectionProperty> serializedItemList =
			inventoryComponent.get().collection("SerializedItemList");

		if (!itemList.isPresent() || !serializedItemList.isPresent()) {
			logger.error("%s has no ItemList/SerializedItemList.%n", component);
			return json;
		}

		final List<Property> rawItems = itemList.get().items;
		final List<Property> rawGuids = serializedItemList.get().items;
		final int count = Math.min(rawItems.size(), rawGuids.size());

		for (int i = 0; i < count; i++) {
			final Property resolved = Property.resolve(rawItems.get(i));
			if (!(resolved instanceof ComplexProperty)) {
				continue;
			}

			final ComplexProperty entry = (ComplexProperty) resolved;
			final Property guidProp = rawGuids.get(i);
			final Object rawGuid = guidProp instanceof SimpleProperty
				? ((SimpleProperty) guidProp).value
				: null;
			final String guid = String.valueOf(rawGuid);

			String baseItem = stringField(entry, "BaseItem");
			if (baseItem == null || baseItem.isEmpty()) {
				final String objectName = itemNamesByID.get(guid.toLowerCase());
				baseItem = objectName == null
					? "" : objectName.replace("(Clone)", "").trim();
			}

			final int stackSize = exactIntField(entry, "StackSize")
				.orElseGet(() -> exactIntField(entry, "stackSize").orElse(1));
			final int uiSlot = exactIntField(entry, "uiSlot").orElse(0);

			final JSONObject itemJson = new JSONObject();
			itemJson.put("guid", guid);
			itemJson.put("baseItem", baseItem);
			itemJson.put("stackSize", stackSize);
			itemJson.put("uiSlot", uiSlot);
			decorateWithCatalog(itemJson, baseItem, soulboundTo, icons);
			items.put(itemJson);
		}

		return json;
	}

	private static void decorateWithCatalog (
		final JSONObject itemJson
		, final String baseItem
		, final Map<String, String> soulboundTo
		, final JSONObject icons) {

		final String key = ItemCatalog.keyOf(baseItem);
		itemJson.put("key", key);

		final String bound = soulboundTo.get(itemJson.optString("guid", "").toLowerCase());
		if (bound != null) {
			itemJson.put("boundTo", bound);
		}

		final ItemCatalog catalog = ItemCatalog.getInstance();
		final Optional<ItemCatalog.Entry> entry = catalog.lookup(baseItem);

		if (!entry.isPresent()) {
			itemJson.put("displayName", prettifyItemName(baseItem));
			itemJson.put("maxStack", 1);
			return;
		}

		itemJson.put("displayName", entry.get().name.isEmpty()
			? prettifyItemName(baseItem)
			: entry.get().name);
		itemJson.put("maxStack", entry.get().maxStack);
		itemJson.put("quest", entry.get().quest);
		itemJson.put("quality", entry.get().quality);
		itemJson.put("filter", entry.get().filter);

		final int sellValue = catalog.sellValue(baseItem, 1);
		if (sellValue > 0) {
			itemJson.put("sellValue", sellValue);
		}

		if (entry.get().value > 0) {
			itemJson.put("value", entry.get().value);
		}

		final JSONArray slots = new JSONArray();
		entry.get().slots.forEach(slots::put);
		itemJson.put("slots", slots);

		final JSONArray classes = new JSONArray();
		entry.get().classes.forEach(classes::put);
		itemJson.put("classes", classes);

		if (!entry.get().icon.isEmpty() && !icons.has(key)) {
			final String data = catalog.iconData(entry.get().icon);
			if (!data.isEmpty()) {
				icons.put(key, data);
			}
		}
	}

	private static String stringField (final ComplexProperty owner, final String name) {
		return Property.find(owner, name)
			.filter(p -> p instanceof SimpleProperty && ((SimpleProperty) p).value instanceof String)
			.map(p -> (String) ((SimpleProperty) p).value)
			.orElse(null);
	}

	private static Optional<Integer> exactIntField (final ComplexProperty owner, final String name) {
		for (final Property field : owner.properties) {
			if (field instanceof SimpleProperty && name.equals(field.name)
				&& ((SimpleProperty) field).value instanceof Number) {

				return Optional.of(((Number) ((SimpleProperty) field).value).intValue());
			}
		}

		return Optional.empty();
	}
}
