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

import com.google.common.collect.ImmutableSet;
import com.google.common.primitives.UnsignedInteger;
import org.apache.commons.io.FileUtils;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.Settings;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.game.DatabaseString;
import uk.me.mantas.eternity.game.EternityDateTime;
import uk.me.mantas.eternity.game.EternityTimeInterval;
import uk.me.mantas.eternity.game.StrongholdGuestHireling;
import uk.me.mantas.eternity.game.StrongholdUpgrade;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.PacketInvariants;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.AbstractMap.SimpleEntry;
import java.util.*;
import java.util.stream.Collectors;

import static java.util.Map.Entry;
import static uk.me.mantas.eternity.EKUtils.*;

public class SavedGameOpener {
	/** Seam for reading {@code MobileObjects.save} (injectable for tests). */
	@FunctionalInterface
	public interface PacketReader {
		Optional<DeserializedPackets> read (File mobileObjectsFile) throws FileNotFoundException;
	}

	// Stronghold scalars the editor exposes. Prestige and Security are plain
	// persisted numbers the game only ever adjusts at the moment an upgrade is
	// built or a hireling is taken on, never recomputed from the lists.
	private static final String[] STRONGHOLD_SCALARS = {
		"Prestige", "Security", "AvailableTurns", "m_currentTurn", "m_Debt"
		, "BonusTurnMoney", "UnviewedEventCount"};

	// Health's own "fill me up" flag: true on a new character, cleared by the
	// first frame that sets health and stamina to their maximum.
	private static final String FULL_HEALTH_ON_LOAD = "m_needs_current_values";

	private static final Logger logger = Logger.getLogger(SavedGameOpener.class);
	private final String saveGameLocation;
	private final PacketReader packetReader;

	private static final Set<String> SUPPORTED_CLASS_NAMES = ImmutableSet.copyOf(new String[] {
			"int", "Integer", "float", "Float", "double", "Double", "boolean", "Boolean", "String", "UnsignedInteger"
			// , "EternityDateTime"
			// , "EternityTimeInterval"
	});

	public SavedGameOpener (final String saveGameLocation) {
		this(saveGameLocation, file -> new PacketDeserializer(file).deserializeEvenIfShort());
	}

	public SavedGameOpener (final String saveGameLocation, final PacketReader packetReader) {
		this.saveGameLocation = saveGameLocation;
		this.packetReader = Objects.requireNonNull(packetReader, "packetReader");
	}

	// What a handler adds about how the save came to be as it is: an Apply's
	// historyStep. Beside the save, never inside a scope Save writes back.
	private final Map<String, Object> besides = new LinkedHashMap<>();

	/** Puts {@code value} into the reply under {@code key}, beside the save. */
	public SavedGameOpener with (final String key, final Object value) {
		besides.put(key, value);
		return this;
	}

	/**
	 * A save that could not be read back at all: not there, or nothing in it
	 * readable. Nothing was answered; a writer takes its edit back and says so.
	 */
	public static final class Unreadable extends Exception {
		private final boolean missing;

		Unreadable (final File file, final boolean missing) {
			super(file.getName() + (missing ? " is not there" : " could not be read") + ".");
			this.missing = missing;
		}

		/** Whether {@code MobileObjects.save} did not exist at all. */
		public boolean isMissing () {
			return missing;
		}

		/** What a writer tells the page: the edit is not in the save. */
		public String takenBack () {
			return "The change was written, but the save could not be read back afterwards ("
				+ getMessage() + "), so it was taken back.";
		}
	}

	/**
	 * Reads the save and builds its JSON snapshot. A save that cannot be read
	 * throws {@link Unreadable}, so a caller after a write can roll back before
	 * answering the page.
	 */
	public JSONObject open () throws Unreadable {
		final File savedgame = new File(saveGameLocation);
		final File mobileObjectsFile = new File(savedgame, "MobileObjects.save");

		if (!mobileObjectsFile.exists()) {
			throw new Unreadable(mobileObjectsFile, true);
		}

		final DeserializedPackets read = deserialize(mobileObjectsFile);
		final SaveModel save = SaveModel.of(read);
		final List<SaveObject> gameObjects = save.objects().stream()
				.filter(object -> object.name() != null)
				.collect(Collectors.toList());

		final float currency = extractCurrency(gameObjects);
		final Optional<Integer> campingSupplies = extractCampingSupplies(gameObjects);
		final Map<String, SaveObject> globals = extractGlobals(gameObjects);
		final Map<String, SaveObject> characters = extractCharacters(gameObjects);
		final List<JSONObject> deadCompanions = extractDeadCompanions(gameObjects, characters);
		final JSONObject inventory = extractInventory(gameObjects, characters);
		final JSONObject abilities = extractAbilities(save, characters);
		final JSONArray grimoires = extractGrimoires(gameObjects);
		final JSONObject validation = validate(read);

		return buildJSON(currency, campingSupplies, globals, characters, deadCompanions, inventory
			, abilities, grimoires, validation);
	}

	// Companions who died in-game have no mobile object left in the save —
	// death is recorded only as a b_X_Dead global. Surface them as synthetic
	// list entries so the UI can offer resurrection.
	private List<JSONObject> extractDeadCompanions (
		final List<SaveObject> gameObjects, final Map<String, SaveObject> characters) {

		final List<JSONObject> dead = new ArrayList<>();
		final Optional<SaveObject> global = gameObjects.stream()
			.filter(object -> object.name().startsWith("InGameGlobal"))
			.findFirst();

		if (!global.isPresent()) {
			return dead;
		}

		final Optional<DictionaryProperty> rawTable = global.get()
			.component("GlobalVariables")
			.flatMap(gv -> gv.dictionary("m_data"));

		if (!rawTable.isPresent()) {
			return dead;
		}

		final Map<String, Object> table = dictionaryValues(rawTable.get());
		final Set<String> presentNames = characters.values().stream()
			.map(SaveObject::name)
			.filter(Objects::nonNull)
			.map(String::toLowerCase)
			.collect(Collectors.toSet());

		// Parents referenced by objects whose owner no longer exists — the
		// only death trace flagless companions (Zahua) leave behind.
		final Set<String> allNames = new HashSet<>();
		for (final SaveObject object : gameObjects) {
			final String name = object.name();
			if (name != null) {
				allNames.add(name);
			}
		}

		final Set<String> orphanParents = new HashSet<>();
		for (final SaveObject object : gameObjects) {
			final String parent = object.parent();
			if (parent != null && !allNames.contains(parent)) {
				orphanParents.add(parent.toLowerCase());
			}
		}

		for (final CompanionRegistry.Companion companion : CompanionRegistry.all()) {
			if (!companion.isDeadIn(table, presentNames, orphanParents)) {
				continue;
			}

			final JSONObject json = new JSONObject();
			json.put("GUID", "dead:" + companion.key);
			json.put("name", localizedName(gameObjects, companion));
			json.put("isCompanion", true);
			json.put("isMainCharacter", false);
			json.put("isDead", true);
			json.put("resurrectable", true);
			json.put("inParty", false);
			json.put("slot", -1);
			json.put("level", 0);
			json.put("className", "Unknown");
			json.put("portrait", portraitFromSubPath(Optional.of(String.format(
				Environment.getInstance().config().companionPortraitPath()
				, companion.portraitName()))));
			json.put("stats", new JSONObject());
			dead.add(json);
		}

		return dead;
	}

	/**
	 * The name to show for a companion who is no longer in the save.
	 *
	 * <p>Living characters are listed under {@code CharacterStats.OverrideName},
	 * which carries whatever the player's language calls them. A dead one has no
	 * object left to read that from, so the registry's English name was used —
	 * which reads oddly in a translated save, sitting in a list of localized
	 * ones. Any leftover copy of that companion (a stronghold roster duplicate,
	 * most often) still has the localized name, so prefer that where it exists.
	 */
	private String localizedName (
		final List<SaveObject> gameObjects, final CompanionRegistry.Companion companion) {

		final String prefix = companion.objectNamePrefix.toLowerCase();
		for (final SaveObject object : gameObjects) {
			if (object.name() == null || !object.name().toLowerCase().startsWith(prefix)) {
				continue;
			}

			final Optional<String> override = object.component("CharacterStats")
				.flatMap(stats -> stats.get("OverrideName"))
				.map(value -> value.toString().trim())
				.filter(value -> !value.isEmpty());

			if (override.isPresent()) {
				return override.get();
			}
		}

		return CompanionRegistry.displayName(companion);
	}

	private float extractCurrency (final List<SaveObject> gameObjects) {
		final Optional<SaveObject> player = gameObjects.stream()
			.filter(object -> object.name() != null
				&& object.name().toLowerCase().startsWith("player_"))
			.findFirst();

		if (!player.isPresent()) {
			logger.error("Unable to find player mobile object.%n");
			return 0f;
		}

		final Optional<Component> inventoryComponent = player.get().component("PlayerInventory");
		if (!inventoryComponent.isPresent()) {
			logger.error("Unable to find PlayerInventory component.");
			return 0f;
		}

		final Optional<Float> currencyValue = inventoryComponent.get().currencyValue("currencyTotalValue");
		if (!currencyValue.isPresent()) {
			logger.error("Unable to find currencyTotalValue in PlayerInventory component.");
			return 0f;
		}

		return currencyValue.get();
	}

	// One number on the player's inventory. The game clamps it to what the
	// difficulty allows only when it changes, so it is shipped as it stands.
	private Optional<Integer> extractCampingSupplies (final List<SaveObject> gameObjects) {
		return gameObjects.stream()
			.filter(object -> object.name() != null
				&& object.name().toLowerCase().startsWith("player_"))
			.findFirst()
			.flatMap(player -> player.component("PlayerInventory"))
			.flatMap(inventory -> inventory.getInt("campingSupplies"));
	}

	// Every party member carries their OWN 16-slot pack — the player's is a
	// PlayerInventory, a companion's a plain Inventory, and the game sets
	// MaxItems from CharacterStats.InventoryMaxSize (16) on both. The four
	// quick-item slots are a QuickbarInventory, and worn gear lives in
	// Equipment as fixed-length UUID arrays. Only the stash (plus the quest
	// and crafting bags) is party-wide, and it hangs off the player alone.
	//
	// Each ItemList entry has a same-index UUID in the parallel
	// SerializedItemList, which is also the ObjectID of the item's own
	// standalone packet elsewhere in the save.
	private JSONObject extractInventory (
		final List<SaveObject> gameObjects, final Map<String, SaveObject> characters) {

		final JSONObject inventory = new JSONObject();
		final JSONArray charactersJson = new JSONArray();
		final JSONObject icons = new JSONObject();

		// Equipment only stores slot UUIDs, so we need to be able to get from
		// a UUID back to the item's own packet, whose ObjectName is the prefab
		// name with a "(Clone)" suffix.
		final Map<String, String> itemNamesByID = new HashMap<>();
		soulboundTo.clear();
		for (final SaveObject object : gameObjects) {
			final String id = object.id();
			if (id != null && object.name() != null) {
				itemNamesByID.put(id.toLowerCase(), object.name());
			}

			// Equippable.WhyCantEquip refuses an item soulbound to someone
			// else, and the binding lives on the item's own packet.
			if (id != null) {
				object.component("EquipmentSoulbind")
					.flatMap(c -> c.get("BoundGuid"))
					.map(Object::toString)
					.filter(guid -> !EquipmentSlots.isEmptyGuid(guid))
					.ifPresent(guid -> soulboundTo.put(id.toLowerCase(), guid));
			}
		}

		inventory.put("characters", charactersJson);
		inventory.put("icons", icons);

		for (final Entry<String, SaveObject> entry : characters.entrySet()) {
			final SaveObject object = entry.getValue();
			final boolean isPlayer =
				object.name().toLowerCase().startsWith("player_");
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

			// Which slots this character actually has is a function of their
			// race and class — Equipment.HasEquipmentSlot gates the grimoire on
			// being a wizard, the head slot on not being godlike, and the pet
			// slot on being the player.
			final String characterClass = characterStat(object, "CharacterClass");
			final String characterRace = characterStat(object, "CharacterRace");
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

			// Never populated by the game; shown by nobody.
			missing.put("Cape");
			characterJson.put("unavailableSlots", missing);

			// Everyone starts with two weapon sets; the third and fourth only
			// unlock through talents (CharacterStats.MaxWeaponSets is
			// 2 + BonusWeaponSets), so the editor greys out the rest.
			characterJson.put("maxWeaponSets",
				EquipmentSlots.BASE_WEAPON_SETS + intStat(object, "BonusWeaponSets"));
			characterJson.put("pack",
				inventoryComponentToJSON(object, packComponent, itemNamesByID, icons));
			characterJson.put(
				"quickbar"
				, inventoryComponentToJSON(
					object, "QuickbarInventory", itemNamesByID, icons));
			characterJson.put("equipment", equipmentToJSON(object, itemNamesByID, icons));

			if (isPlayer) {
				inventory.put(
					"stash"
					, inventoryComponentToJSON(
						object, "StashInventory", itemNamesByID, icons));
			}

			charactersJson.put(characterJson);
		}

		return inventory;
	}

	// Abilities, spells and talents, per character.
	//
	// Each ability is a standalone object parented to its owner, so what a
	// character "knows" is just which objects hang off them — CharacterStats
	// rebuilds its list from exactly that on load. Talents are the odd one out:
	// they are only prefab names in CharacterStats.m_serializedTalents, with
	// the abilities they grant existing as separate objects alongside.
	private JSONObject extractAbilities (
		final SaveModel save, final Map<String, SaveObject> characters) {

		final JSONObject abilities = new JSONObject();
		final JSONArray charactersJson = new JSONArray();
		final AbilityCatalog catalog = AbilityCatalog.getInstance();
		final Map<String, Map<String, SaveObject>> ownedByParent =
			AbilityManager.abilitiesByOwner(save);

		abilities.put("characters", charactersJson);
		abilities.put("catalogued", catalog.size());

		for (final Entry<String, SaveObject> entry : characters.entrySet()) {
			final SaveObject object = entry.getValue();

			// Stored/roster duplicates carry no stats to speak of.
			if (!object.component("CharacterStats").isPresent()) {
				continue;
			}

			final JSONObject characterJson = new JSONObject();
			characterJson.put("guid", entry.getKey());
			characterJson.put("objectName", object.name());

			final String characterClass = characterStat(object, "CharacterClass");
			characterJson.put("characterClass", characterClass);
			characterJson.put("characterSubrace", characterStat(object, "CharacterSubrace"));
			characterJson.put("level", intStat(object, "Level"));

			// A handful of abilities are the Watcher's alone, and the racial
			// table is gated on subrace, so both have to reach the browser.
			characterJson.put("isPlayer"
				, object.name() != null
					&& object.name().toLowerCase().startsWith("player_"));

			final JSONArray owned = new JSONArray();
			final Map<String, SaveObject> charAbilities = object.name() == null
				? Collections.emptyMap()
				: ownedByParent.getOrDefault(object.name(), Collections.emptyMap());
			for (final Entry<String, SaveObject> ability : charAbilities.entrySet()) {
				owned.put(abilityToJSON(ability.getKey(), ability.getValue()));
			}

			characterJson.put("abilities", owned);
			characterJson.put("talents", talentsToJSON(object));

			// Which options this character may be offered, straight out of the
			// game's own AbilityProgressionTable rather than guessed at.
			characterJson.put(
				"progressionTable", progressionTableFor(object, characterClass));

			charactersJson.put(characterJson);
		}

		return abilities;
	}

	/**
	 * Every grimoire in the save and what it holds.
	 *
	 * <p>A grimoire is an item and {@code Grimoire.Find()} reads the component
	 * off whatever sits in the wearer's Grimoire slot, so the spells belong to
	 * the item rather than to any character — one in the stash is as real as
	 * one being carried, and it keeps its spells when it changes hands.
	 *
	 * <p>Only {@code SerializedSpellNames} is read. The class also declares
	 * {@code SerializedSpells}, but that is a {@code SpellChapter[8]} of object
	 * references and every chapter comes back all-null; the names setter is
	 * what rebuilds the chapters on load.
	 *
	 * <p>Display name and icon are deliberately not repeated here: the item is
	 * already in the inventory payload with both, keyed by this same GUID.
	 */
	private JSONArray extractGrimoires (final List<SaveObject> gameObjects) {
		final JSONArray grimoires = new JSONArray();
		final AbilityCatalog catalog = AbilityCatalog.getInstance();

		for (final SaveObject object : gameObjects) {
			final Optional<Component> component = object.component("Grimoire");
			if (!component.isPresent()) {
				continue;
			}

			final JSONObject grimoire = new JSONObject();
			grimoire.put("guid", object.id());
			grimoire.put("prefab", object.name() == null
				? "" : object.name().replace("(Clone)", "").trim());

			// The ObjectName of whoever carries it, which is how the save
			// records ownership for every item.
			grimoire.put("holder", object.parent() == null ? "" : object.parent());

			final JSONArray spells = new JSONArray();
			component.get().valueList("SerializedSpellNames")
				.ifPresent(list -> {
					for (final String name : list.strings()) {
						spells.put(spellToJSON(catalog, name));
					}
				});

			grimoire.put("spells", spells);
			grimoires.put(grimoire);
		}

		return grimoires;
	}

	/**
	 * One entry of a grimoire's spell list. The save holds nothing but the
	 * prefab name; the level that decides its chapter, and the name a player
	 * would recognise, come from the ability catalog.
	 */
	private JSONObject spellToJSON (final AbilityCatalog catalog, final String prefab) {
		final JSONObject spell = new JSONObject();
		spell.put("prefab", prefab);
		spell.put("key", AbilityCatalog.keyOf(prefab));

		final Optional<AbilityCatalog.Entry> entry = catalog.lookup(prefab);
		if (!entry.isPresent()) {
			spell.put("displayName", prettifyPrefabName(prefab));
			spell.put("spellLevel", 0);
			return spell;
		}

		spell.put("displayName", entry.get().name.isEmpty()
			? prettifyPrefabName(prefab) : entry.get().name);
		spell.put("description", entry.get().description);
		spell.put("spellLevel", entry.get().spellLevel);
		spell.put("level", entry.get().level);
		return spell;
	}

	private JSONObject abilityToJSON (
		final String guid, final SaveObject object) {

		final JSONObject json = new JSONObject();
		final String prefab = object.name() == null
			? "" : object.name().replace("(Clone)", "").trim();

		json.put("guid", guid);
		json.put("prefab", prefab);

		// EffectType is what the object was instantiated as, which is how the
		// game itself tells a talent's ability apart from a class ability.
		for (final Component component : object.components()) {
			final Optional<Property> effectProp = component.variable("EffectType");
			if (!effectProp.isPresent()) {
				continue;
			}

			json.put("component", component.type() == null ? "" : component.type());
			final Object effect = effectProp.get() instanceof SimpleProperty
				? ((SimpleProperty) effectProp.get()).value
				: null;
			json.put("effect", effect == null ? "" : effect.toString());
			break;
		}

		decorateWithAbilityCatalog(json, prefab);
		return json;
	}

	private JSONArray talentsToJSON (final SaveObject object) {
		final JSONArray talents = new JSONArray();
		object.component("CharacterStats")
			.flatMap(stats -> stats.valueList("m_serializedTalents"))
			.ifPresent(list -> {
				for (final String prefab : list.strings()) {
					final JSONObject json = new JSONObject();
					json.put("prefab", prefab);
					decorateWithAbilityCatalog(json, prefab);
					talents.put(json);
				}
			});

		return talents;
	}

	/**
	 * The progression table whose options this character sees. Story companions
	 * have their own on top of their class's, carrying the abilities only they
	 * can take. The table is named after the companion, which is not always
	 * what their object is called — Durance's object is Companion_GGP — so the
	 * registry does the translating rather than the object name.
	 */
	private String progressionTableFor (
		final SaveObject object, final String characterClass) {

		final String name = object.name() == null ? "" : object.name();
		if (!name.startsWith("Companion_")) {
			return "";
		}

		final AbilityCatalog catalog = AbilityCatalog.getInstance();
		final String lowered = name.toLowerCase();

		for (final CompanionRegistry.Companion companion : CompanionRegistry.all()) {
			if (!lowered.startsWith(companion.objectNamePrefix.toLowerCase())) {
				continue;
			}

			// Most tables are named after the object (Companion_GM -> gm), the
			// expansion companions carry their pack's prefix (px1_caroc), and
			// Durance is named after himself rather than his object.
			final String fromObject = companion.objectNamePrefix
				.substring("Companion_".length()).toLowerCase();

			final String fromKey = companion.key.toLowerCase();

			for (final String candidate : new String[] {
				fromObject, "px1_" + fromObject, "px2_" + fromObject
				, fromKey, "px1_" + fromKey, "px2_" + fromKey}) {

				if (catalog.hasProgressionTable(candidate)) {
					return candidate;
				}
			}

			return "";
		}

		return "";
	}

	// Deliberately records only the icon's file name, never its bytes. Ability
	// art is as bulky as the item art the inventory already ships, and a save
	// with a full party pushed the opener's single reply past what the JCEF
	// bridge will carry — the UI asks BrowseAbilities for the handful of icons
	// actually on screen instead.
	private void decorateWithAbilityCatalog (
		final JSONObject json, final String prefab) {

		final Optional<AbilityCatalog.Entry> entry =
			AbilityCatalog.getInstance().lookup(prefab);

		if (!entry.isPresent()) {
			json.put("name", prettifyPrefabName(prefab));
			return;
		}

		final AbilityCatalog.Entry ability = entry.get();
		json.put("name", ability.name.isEmpty() ? prettifyPrefabName(prefab) : ability.name);
		json.put("key", AbilityCatalog.keyOf(prefab));

		if (!ability.description.isEmpty()) {
			json.put("description", ability.description);
		}

		if (!ability.kind.isEmpty()) {
			json.put("kind", ability.kind);
		}

		if (!ability.characterClass.isEmpty()) {
			json.put("class", ability.characterClass);
		}

		if (ability.spellLevel > 0) {
			json.put("spellLevel", ability.spellLevel);
		}

		if (ability.level > 0) {
			json.put("level", ability.level);
		}

		if (ability.passive) {
			json.put("passive", true);
		}

		if (!ability.category.isEmpty()) {
			json.put("category", ability.category);
		}

		if (!ability.icon.isEmpty()) {
			json.put("icon", ability.icon);
		}
	}

	private static String prettifyPrefabName (final String prefab) {
		return prefab.replace('_', ' ').trim();
	}

	private static int intStat (final SaveObject object, final String variable) {
		return object.component("CharacterStats")
			.flatMap(stats -> stats.getInt(variable))
			.orElse(0);
	}

	private static String characterStat (final SaveObject object, final String variable) {
		return object.component("CharacterStats")
			.flatMap(stats -> stats.get(variable))
			.map(Object::toString)
			.orElse("");
	}

	private JSONObject equipmentToJSON (
		final SaveObject object
		, final Map<String, String> itemNamesByID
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
				? equippedItemToJSON(equipped.get(i), itemNamesByID, icons)
				: JSONObject.NULL);

			slots.put(slot);
		}

		// WeaponSetsSerialized is a flat list of primary/secondary pairs.
		final List<String> weapons = guidStrings(
			equipment.get().collection("WeaponSetsSerialized").orElse(null));

		for (int i = 0; i + 1 < weapons.size(); i += 2) {
			final JSONObject set = new JSONObject();
			set.put("index", i / 2);
			set.put("primary", equippedItemToJSON(weapons.get(i), itemNamesByID, icons));
			set.put("secondary", equippedItemToJSON(weapons.get(i + 1), itemNamesByID, icons));
			weaponSets.put(set);
		}

		equipment.get().getInt("SelectedWeaponSetSerialized")
			.ifPresent(selected -> json.put("selectedSet", selected));

		return json;
	}

	private Object equippedItemToJSON (
		final String guid
		, final Map<String, String> itemNamesByID
		, final JSONObject icons) {

		if (EquipmentSlots.isEmptyGuid(guid)) {
			return JSONObject.NULL;
		}

		final String objectName = itemNamesByID.get(guid.toLowerCase());
		if (objectName == null) {
			return JSONObject.NULL;
		}

		// "PX2_War_Hammer_Abydons_Hammer(Clone)" -> the catalog key.
		final String prefabName = objectName.replace("(Clone)", "").trim();
		final JSONObject json = new JSONObject();
		json.put("guid", guid);
		json.put("baseItem", prefabName);
		json.put("stackSize", 1);
		json.put("uiSlot", -1);
		decorateWithCatalog(json, prefabName, icons);

		return json;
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

	private JSONObject inventoryComponentToJSON (
		final SaveObject ownerObject
		, final String component
		, final Map<String, String> itemNamesByID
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

			// Some entries — quick-bar slots especially — carry no BaseItem at
			// all; the game identifies them purely through the GUIDLink in
			// SerializedItemList. Fall back to the item's own packet, whose
			// ObjectName is the prefab name plus a "(Clone)" suffix.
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
			decorateWithCatalog(itemJson, baseItem, icons);
			items.put(itemJson);
		}

		return json;
	}

	// Item ObjectID -> the ObjectID of the character it is soulbound to, for
	// this open only.
	private final Map<String, String> soulboundTo = new HashMap<>();

	// Real names and icons come from the catalog extracted out of the game's
	// asset bundles; without one we degrade to a prettified file name.
	private void decorateWithCatalog (
		final JSONObject itemJson, final String baseItem, final JSONObject icons) {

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

		// What a store would pay for one, so the UI can total a selection
		// without asking again. Sent per item rather than per stack: the stack
		// size is the UI's to change while items are being moved around.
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

		// Icons repeat constantly across a party, so they're sent once in a
		// shared map keyed by catalog key rather than inline per item.
		if (!entry.get().icon.isEmpty() && !icons.has(key)) {
			final String data = catalog.iconData(entry.get().icon);
			if (!data.isEmpty()) {
				icons.put(key, data);
			}
		}
	}

	// The save only stores a prefab file path — the real display names live
	// in the game's binary asset bundles, which would need a separate
	// item-catalog project to parse. This is an honest approximation:
	// "Rings/Ring_PREORDER_Gauns_Pledge.prefab" -> "Ring PREORDER Gauns Pledge".
	public static String prettifyItemName (final String baseItem) {
		if (baseItem == null || baseItem.isEmpty()) {
			return "(unknown item)";
		}

		final String fileName = baseItem.substring(baseItem.lastIndexOf('/') + 1);
		final String withoutExtension = fileName.endsWith(".prefab")
			? fileName.substring(0, fileName.length() - ".prefab".length())
			: fileName;

		return withoutExtension.replace('_', ' ').trim();
	}

	private static JSONObject globalsToJSON (final SaveObject global) {
		final JSONObject json = new JSONObject();

		for (final String usefulGlobal : Environment.getInstance().config().usefulGlobals()) {
			final Optional<Component> component = global.component(usefulGlobal);

			if (usefulGlobal.equals("GlobalVariables") && component.isPresent()) {
				component.get().dictionary("m_data").ifPresent(dict ->
					json.put("GlobalVariables", dictionaryScalars(dict)));
				continue;
			}

			if (component.isPresent()) {
				json.put(usefulGlobal, componentScalars(component.get()));
			}
		}

		return json;
	}

	private Optional<JSONObject> charactersToJSON (final Entry<String, SaveObject> entry) {
		final JSONObject jsonObject = new JSONObject();
		jsonObject.put("GUID", entry.getKey());

		final SaveObject object = entry.getValue();
		final boolean isCompanion = detectCompanion(object);
		final boolean isDead = detectDead(object);
		String name = extractName(object);

		final Optional<Map<String, JSONObject>> stats = extractCharacterStats(object);
		if (!stats.isPresent()) {
			// This is a stored character that is not presently in the party.
			return Optional.empty();
		}

		final JSONObject override = stats.get().get("OverrideName");
		final Object overrideValue = override != null ? override.opt("value") : null;
		if (overrideValue instanceof String && !((String) overrideValue).isEmpty()) {
			name = (String) overrideValue;
		} else if (isCompanion) {
			// Keep the save's OverrideName empty; it lets the game choose its own
			// language on load. The editor resolves the official display name
			// independently from the selected game-language table.
			name = CompanionRegistry.displayNameFor(object.name(), "").orElse(name);
		}

		jsonObject.put("isCompanion", isCompanion);
		jsonObject.put("isMainCharacter", object.name().toLowerCase().startsWith("player_"));
		jsonObject.put("isDead", isDead);
		jsonObject.put("inParty", detectInParty(object));
		jsonObject.put("slot", extractPartySlot(object));
		jsonObject.put("level", extractLevel(object));
		jsonObject.put("className", extractClassName(object));
		jsonObject.put("name", name);
		jsonObject.put("portrait", extractPortrait(object, isCompanion));
		jsonObject.put("stats", stats.get());

		// The picture alone cannot say which portrait is in use. The save's own
		// two strings can, and they are what an edit writes back -- shipped in
		// the same {type, value} shape as stats so ChangesSaver's existing
		// scalar path handles them without a special case.
		extractComponentScalars(object, "Portrait")
			.ifPresent(paths -> jsonObject.put("portraitPaths", paths));

		// Healing is the game's own flag rather than a number worked out here:
		// the first frame after a load answers it by filling health and stamina
		// to the maximum the game computes from class, level, Constitution and
		// whatever is active. Only the flag travels, since Save writes back
		// whatever it is sent and the rest of Health is the game's. A save from
		// before the flag existed has none to set.
		extractComponentScalars(object, "Health")
			.map(scalars -> scalars.get(FULL_HEALTH_ON_LOAD))
			.ifPresent(flag ->
				jsonObject.put("health", new JSONObject().put(FULL_HEALTH_ON_LOAD, flag)));

		return Optional.of(jsonObject);
	}

	/**
	 * Whether the save is self-consistent, checked here because every manager
	 * re-opens through the opener after applying — so a structural mistake the
	 * editor made surfaces at once rather than as items silently missing the
	 * next time the game loads.
	 *
	 * <p>A file that could be read only in part says so: whatever came after
	 * the damage is not there to show, and nothing will write the save back.
	 * The count is not otherwise compared with the contents — a whole read
	 * stops at the count, so the two agree by construction. That check earns
	 * its keep against a tree built in memory, not one just read off disk.
	 */
	private JSONObject validate(final DeserializedPackets read) {
		final JSONObject validation = new JSONObject();
		final JSONArray problems = new JSONArray();
		validation.put("problems", problems);

		final List<PacketInvariants.Breach> found = new ArrayList<>();
		PacketInvariants.shortRead(read).ifPresent(found::add);
		if (read != null) {
			found.addAll(read.initialBreaches());
		}

		for (final PacketInvariants.Breach breach : found) {
			final JSONObject json = new JSONObject();
			json.put("kind", breach.kind.name());
			json.put("objectName", breach.objectName);
			json.put("objectID", breach.objectID);
			json.put("detail", breach.detail);
			problems.put(json);

			logger.error("Save validation: %s%n", breach);
		}

		return validation;
	}

	private JSONObject buildJSON(
			final float currency, final Optional<Integer> campingSupplies,
			final Map<String, SaveObject> globals,
			final Map<String, SaveObject> characters, final List<JSONObject> deadCompanions,
			final JSONObject inventory, final JSONObject abilities,
			final JSONArray grimoires, final JSONObject validation) {

		final JSONObject json = new JSONObject();

		json.put("currency", currency);
		campingSupplies.ifPresent(count -> json.put("campingSupplies", count));
		json.put("achievementsDisabled", detectAchievementsDisabled(globals));
		json.put("inventory", inventory);
		json.put("abilities", abilities);
		json.put("stronghold", extractStronghold(globals));
		json.put("grimoires", grimoires);
		json.put("validation", validation);

		final Map<String, JSONObject> jsonGlobals = globals.entrySet().stream()
				.map(entry -> new SimpleEntry<>(entry.getKey(), globalsToJSON(entry.getValue())))
				.collect(Collectors.toMap(Entry::getKey, Entry::getValue));
		json.put("globals", jsonGlobals);

		final JSONObject[] jsonCharacters = characters.entrySet().stream()
				.map(this::charactersToJSON)
				.filter(Optional::isPresent)
				.map(Optional::get)
				.toArray(JSONObject[]::new);
		final JSONArray charactersArray = new JSONArray(jsonCharacters);
		deadCompanions.forEach(charactersArray::put);
		json.put("characters", charactersArray);
		besides.forEach(json::put);

		return json;
	}

	// Caed Nua, as far as a save records it: whether the player owns it at all
	// (SerializedIsActivated), the handful of scalars the stronghold screen is
	// built out of, and which StrongholdUpgrade.Type values are in
	// m_upgradesBuilt.
	//
	// A save stores those upgrades by enum ordinal and nothing else, so the
	// catalog rides along with them -- the display name, price, prerequisite
	// and the Prestige/Security each one is worth all live in the game's own
	// asset rather than in the save.
	private JSONObject extractStronghold (final Map<String, SaveObject> globals) {
		final JSONObject json = new JSONObject();
		final StrongholdCatalog catalog = StrongholdCatalog.getInstance();

		final JSONArray upgrades = new JSONArray();
		json.put("upgrades", upgrades);
		json.put("activated", false);
		json.put("maxHirelings", catalog.maxHirelings());
		json.put("hirelings", new JSONArray());
		json.put("prisoners", new JSONArray());

		for (final String scalar : STRONGHOLD_SCALARS) {
			json.put(scalar.toLowerCase(), 0);
		}

		final JSONArray catalogJson = new JSONArray();
		for (final StrongholdCatalog.Upgrade upgrade : catalog.all()) {
			final JSONObject entry = new JSONObject();
			entry.put("key", upgrade.key);
			entry.put("name", upgrade.name);
			entry.put("description", upgrade.description);
			entry.put("cost", upgrade.cost);
			entry.put("days", upgrade.days);
			entry.put("prestige", upgrade.prestige);
			entry.put("security", upgrade.security);
			entry.put("destructible", upgrade.destructible);
			entry.put("hasBoon", upgrade.hasBoon);

			if (upgrade.hasPrerequisite()) {
				entry.put("prerequisite", upgrade.prerequisite);
			}

			final String icon = catalog.iconData(upgrade.icon);
			if (!icon.isEmpty()) {
				entry.put("icon", icon);
			}

			catalogJson.put(entry);
		}

		json.put("catalog", catalogJson);

		final Optional<Component> stronghold =
			Optional.ofNullable(globals.get("InGameGlobal"))
				.flatMap(global -> global.component("Stronghold"));

		if (!stronghold.isPresent()) {
			return json;
		}

		final Component sh = stronghold.get();
		json.put("activated", sh.getBoolean("SerializedIsActivated").orElse(false));

		for (final String scalar : STRONGHOLD_SCALARS) {
			sh.getInt(scalar).ifPresent(value -> json.put(scalar.toLowerCase(), value));
		}

		json.put("erlTax", sh.getBoolean("IsErlTaxActive").orElse(false));
		json.put("disabled", sh.getBoolean("m_disabled").orElse(false));

		sh.collection("m_upgradesBuilt").ifPresent(built -> {
			for (final Property item : built.items) {
				final Object entry = item instanceof SimpleProperty
					? ((SimpleProperty) item).value
					: null;
				if (!(entry instanceof StrongholdUpgrade.Type)) {
					continue;
				}

				// Match on the ordinal the save actually stores: our mirror
				// enum and the game disagree about one spelling.
				upgrades.put(catalog.lookup((StrongholdUpgrade.Type) entry)
					.map(u -> u.key)
					.orElse(String.valueOf(entry)));
			}
		});

		json.put("hirelings", hirelingsFromTree(sh.collection("m_hirelingsHired").orElse(null)));
		json.put("prisoners", prisonersFromTree(sh.collection("m_prisoners").orElse(null)));
		json.put("companionsStored",
			sh.collection("SerializedStoredGuids").map(list -> list.items.size()).orElse(0));

		return json;
	}

	static JSONArray hirelingsFromTree (final CollectionProperty collection) {
		final JSONArray list = new JSONArray();
		if (collection == null) {
			return list;
		}

		for (final Property raw : collection.items) {
			final Property resolved = Property.resolve(raw);
			if (!(resolved instanceof ComplexProperty)) {
				continue;
			}

			final ComplexProperty hireling = (ComplexProperty) resolved;
			final String key = orEmpty(stringField(hireling, "HiredGlobalVariableName"));
			final int nameId = intField(hireling, "SerializedNameId", 0);
			final JSONObject json = new JSONObject();
			json.put("key", key);
			json.put("name", GameText.getInstance()
				.lookup(DatabaseString.StringTableType.Characters, nameId)
				.orElse(nameFromGlobal(key)));
			json.put("costPerDay", intField(hireling, "CostPerDay", 0));
			json.put("prestige", intField(hireling, "PrestigeAdjustment", 0));
			json.put("security", intField(hireling, "SecurityAdjustment", 0));
			json.put("paid", boolField(hireling, "Paid"));
			json.put("leaving", boolField(hireling, "IsLeaving"));
			json.put("guest", hireling.type != null
				&& hireling.type.type == StrongholdGuestHireling.class);
			list.put(json);
		}

		return list;
	}

	static JSONArray prisonersFromTree (final CollectionProperty collection) {
		final JSONArray list = new JSONArray();
		if (collection == null) {
			return list;
		}

		for (final Property raw : collection.items) {
			final Property resolved = Property.resolve(raw);
			if (!(resolved instanceof ComplexProperty)) {
				continue;
			}

			final ComplexProperty prisoner = (ComplexProperty) resolved;
			final String key = orEmpty(stringField(prisoner, "GlobalVariableName"));
			final JSONObject json = new JSONObject();
			json.put("key", key);
			json.put("name", databaseStringText(prisoner, "PrisonerName").orElse(nameFromGlobal(key)));
			json.put("description", databaseStringText(prisoner, "PrisonerDescription").orElse(""));
			list.put(json);
		}

		return list;
	}

	private static Optional<String> databaseStringText (
		final ComplexProperty owner, final String field) {

		final Optional<Property> dbString = Property.find(owner, field).map(Property::resolve);
		if (!dbString.isPresent() || !(dbString.get() instanceof ComplexProperty)) {
			return Optional.empty();
		}

		final ComplexProperty struct = (ComplexProperty) dbString.get();
		final Optional<Object> table = Property.find(struct, "StringTableSerialized")
			.filter(p -> p instanceof SimpleProperty)
			.map(p -> ((SimpleProperty) p).value);
		final Optional<Integer> id = Property.find(struct, "StringIDSerialized")
			.filter(p -> p instanceof SimpleProperty && ((SimpleProperty) p).value instanceof Integer)
			.map(p -> (Integer) ((SimpleProperty) p).value);

		if (table.isPresent() && table.get() instanceof DatabaseString.StringTableType && id.isPresent()) {
			return GameText.getInstance().lookup(
				(DatabaseString.StringTableType) table.get(), id.get());
		}

		return Optional.empty();
	}

	// Without the game's own text, the global is the one name the save itself
	// carries: b_warden_wilds_hireling reads "Warden Wilds", and that beats an
	// empty row.
	private static String nameFromGlobal (final String global) {
		String name = global.replaceFirst("(?i)^b_", "")
			.replaceFirst("(?i)_(hireling|prisoner)$", "");

		final StringBuilder words = new StringBuilder();
		for (final String word : name.split("_")) {
			if (word.isEmpty()) {
				continue;
			}

			if (words.length() > 0) {
				words.append(' ');
			}

			words.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}

		return words.length() > 0 ? words.toString() : "(unnamed)";
	}

	private static String orEmpty (final String value) {
		return value == null ? "" : value;
	}

	// The game gates achievement unlocks on exactly one flag:
	// AchievementTracker.m_disableAchievements (set by the console's
	// IRoll20s). GameState.CheatsEnabled is intentionally NOT considered —
	// it only gates runtime cheat effects, and the editor's achievements
	// toggle leaves it alone so those effects keep working.
	private boolean detectAchievementsDisabled (final Map<String, SaveObject> globals) {
		for (final SaveObject global : globals.values()) {
			if (global.component("AchievementTracker")
					.flatMap(c -> c.getBoolean("m_disableAchievements"))
					.orElse(false)) {
				return true;
			}
		}

		return false;
	}

	private boolean detectCompanion (final SaveObject object) {
		final String objectName = object.name().toLowerCase();
		return objectName.startsWith("companion_") && !objectName.startsWith("companion_generic");
	}

	private Optional<Map<String, JSONObject>> extractCharacterStats (final SaveObject object) {
		return extractComponentScalars(object, "CharacterStats");
	}

	/** Every scalar on one component, in the {type, value} shape the UI edits. */
	private Optional<Map<String, JSONObject>> extractComponentScalars (
		final SaveObject object, final String component) {

		return object.component(component).map(SavedGameOpener::componentScalars);
	}

	private static Map<String, JSONObject> componentScalars (final Component component) {
		final Map<String, JSONObject> scalars = new LinkedHashMap<>();
		for (final Entry<String, Property> entry : component.entries().entrySet()) {
			final Property prop = entry.getValue();
			if (prop instanceof SimpleProperty) {
				final Object value = ((SimpleProperty) prop).value;
				if (value != null && isSupportedType(value)) {
					scalars.put(entry.getKey(), recordType(value));
				}
			}
		}

		return scalars;
	}

	private static Map<String, JSONObject> dictionaryScalars (final DictionaryProperty dict) {
		final Map<String, JSONObject> scalars = new LinkedHashMap<>();
		for (final Entry<Property, Property> entry : dict.items) {
			if (entry == null || !(entry.getKey() instanceof SimpleProperty)) {
				continue;
			}

			final Object key = ((SimpleProperty) entry.getKey()).value;
			final Property valProp = Property.resolve(entry.getValue());
			if (key != null && valProp instanceof SimpleProperty) {
				final Object value = ((SimpleProperty) valProp).value;
				if (value != null && isSupportedType(value)) {
					scalars.put(key.toString(), recordType(value));
				}
			}
		}

		return scalars;
	}

	private static Map<String, Object> dictionaryValues (final DictionaryProperty dict) {
		final Map<String, Object> values = new LinkedHashMap<>();
		for (final Entry<Property, Property> entry : dict.items) {
			if (entry == null || !(entry.getKey() instanceof SimpleProperty)) {
				continue;
			}

			final Object key = ((SimpleProperty) entry.getKey()).value;
			final Property valProp = Property.resolve(entry.getValue());
			if (key != null && valProp instanceof SimpleProperty) {
				final Object value = ((SimpleProperty) valProp).value;
				if (value != null) {
					values.put(key.toString(), value);
				}
			}
		}

		return values;
	}

	private static String stringField (final ComplexProperty owner, final String name) {
		return Property.find(owner, name)
			.filter(p -> p instanceof SimpleProperty && ((SimpleProperty) p).value instanceof String)
			.map(p -> (String) ((SimpleProperty) p).value)
			.orElse(null);
	}

	private static int intField (final ComplexProperty owner, final String name, final int fallback) {
		return Property.find(owner, name)
			.filter(p -> p instanceof SimpleProperty && ((SimpleProperty) p).value instanceof Number)
			.map(p -> ((Number) ((SimpleProperty) p).value).intValue())
			.orElse(fallback);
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

	private static boolean boolField (final ComplexProperty owner, final String name) {
		return Property.find(owner, name)
			.filter(p -> p instanceof SimpleProperty)
			.map(p -> Boolean.TRUE.equals(((SimpleProperty) p).value))
			.orElse(false);
	}

	private static JSONObject recordType(final Object obj) {
		final JSONObject json = new JSONObject();
		json.put("type", obj.getClass().getName());

		if (obj.getClass().isEnum()) {
			json.put("value", enumConstantName(obj).orElse(""));
		} else if (obj instanceof UnsignedInteger) {
			json.put("value", ((UnsignedInteger) obj).longValue());
		} else if (obj instanceof EternityDateTime) {
			json.put("value", ((EternityDateTime) obj).TotalSeconds);
		} else if (obj instanceof EternityTimeInterval) {
			json.put("value", ((EternityTimeInterval) obj).SerializedSeconds);
		} else {
			json.put("value", obj);
		}

		return json;
	}

	private static boolean isSupportedType(final Object obj) {
		final String cls = obj.getClass().getSimpleName();
		return SUPPORTED_CLASS_NAMES.contains(cls) || obj.getClass().isEnum();
	}

	private String extractName (final SaveObject object) {
		return extractCharacterName(object.name());
	}

	private boolean detectInParty (final SaveObject object) {
		return object.component("PartyMemberAI")
			.flatMap(ai -> ai.getBoolean("IsActiveInParty"))
			.orElse(false);
	}

	private int extractPartySlot (final SaveObject object) {
		return object.component("PartyMemberAI")
			.flatMap(c -> c.getInt("AssignedSlot"))
			.orElse(-1);
	}

	private int extractLevel (final SaveObject object) {
		return object.component("CharacterStats")
			.flatMap(c -> c.getInt("Level"))
			.orElse(0);
	}

	private String extractClassName (final SaveObject object) {
		final Optional<Object> cls = object.component("CharacterStats")
			.flatMap(c -> c.get("CharacterClass"));

		// Unknown enum values deserialize to their raw Integer.
		return cls.filter(v -> v.getClass().isEnum())
			.map(v -> ((Enum) v).name())
			.orElse("Unknown");
	}

	private boolean detectDead (final SaveObject object) {
		return object.component("Health")
			.flatMap(c -> c.getFloat("CurrentHealth"))
			.map(hp -> hp == 0f)
			.orElse(false);
	}

	private String extractPortrait (final SaveObject object, final boolean isCompanion) {
		Optional<String> portraitSubPath = object.component("Portrait")
			.flatMap(c -> c.getString("m_textureLargePath"));

		if (isCompanion && portraitSubPath.orElse("").length() < 1) {
			final String portraitSlug = CompanionRegistry.byObjectName(object.name())
				.map(CompanionRegistry.Companion::portraitName)
				.orElse(extractName(object).toLowerCase().replace(" ", "_"));
			portraitSubPath = Optional.of(
					String.format(
							Environment.getInstance().config().companionPortraitPath(),
							portraitSlug));
		}

		return portraitFromSubPath(portraitSubPath);
	}

	private String portraitFromSubPath(final Optional<String> portraitSubPath) {
		final JSONObject settings = Settings.getInstance().json;

		if (!portraitSubPath.isPresent()) {
			return "";
		}

		final String installationPath;
		try {
			installationPath = settings.getString("gameLocation");
		} catch (final JSONException e) {
			return "";
		}

		final Path portraitPath = Paths.get(installationPath)
				.resolve(Environment.getInstance().config().pillarsDataDirectory())
				.resolve(portraitSubPath.get())
				.normalize();

		if (!portraitPath.toFile().exists()) {
			logger.error(
					"Game files contained reference to portrait at '%s' "
							+ "but it didn't exist.%n",
					portraitPath.toString());

			return "";
		}

		try {
			final byte[] portraitData = FileUtils.readFileToByteArray(portraitPath.toFile());
			return Base64.getEncoder().encodeToString(portraitData);
		} catch (final IOException e) {
			logger.error(
					"Unable to open portrait file '%s': %s%n", portraitPath.toString(), e.getMessage());
		}

		return "";
	}

	private Map<String, SaveObject> extractGlobals (final List<SaveObject> gameObjects) {
		final Map<String, SaveObject> globals = new HashMap<>();
		for (final SaveObject object : gameObjects) {
			if (object.name().startsWith("Global")
					|| object.name().startsWith("InGameGlobal")) {

				globals.put(object.name().replace("(Clone)", ""), object);
			}
		}

		return globals;
	}

	private Map<String, SaveObject> extractCharacters (final List<SaveObject> gameObjects) {
		final Map<String, SaveObject> characters = new HashMap<>();
		for (final SaveObject object : gameObjects) {
			final String objectName = object.name().toLowerCase();

			if (object.id() != null
					&& (objectName.startsWith("player_")
							|| objectName.startsWith("companion_"))) {

				characters.put(object.id(), object);
			}
		}

		return characters;
	}

	// Whatever of the file can be read: a damaged save is still shown, with the
	// validation strip saying it is not all there, and nothing writes it back.
	private DeserializedPackets deserialize(final File mobileObjectsFile) throws Unreadable {
		try {
			return packetReader.read(mobileObjectsFile)
				.orElseThrow(() -> new Unreadable(mobileObjectsFile, false));
		} catch (final FileNotFoundException e) {
			throw new Unreadable(mobileObjectsFile, false);
		}
	}
}
