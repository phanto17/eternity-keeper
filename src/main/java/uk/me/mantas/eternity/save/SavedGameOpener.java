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
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.PacketInvariants;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Opens an unpacked save directory and builds the JSON snapshot sent to the UI
 * by coordinating domain-specific extractors ({@link CharacterExtractor},
 * {@link InventoryExtractor}, {@link AbilityAndGrimoireExtractor},
 * {@link StrongholdExtractor}) and {@link PacketInvariants} validation.
 */
public class SavedGameOpener {
	/** Seam for reading {@code MobileObjects.save} (injectable for tests). */
	@FunctionalInterface
	public interface PacketReader {
		Optional<DeserializedPackets> read (File mobileObjectsFile) throws FileNotFoundException;
	}

	private static final Logger logger = Logger.getLogger(SavedGameOpener.class);
	private final String saveGameLocation;
	private final PacketReader packetReader;

	// What a handler adds about how the save came to be as it is: an Apply's
	// historyStep. Beside the save, never inside a scope Save writes back.
	private final Map<String, Object> besides = new LinkedHashMap<>();

	public SavedGameOpener (final String saveGameLocation) {
		this(saveGameLocation, file -> new PacketDeserializer(file).deserializeEvenIfShort());
	}

	public SavedGameOpener (final String saveGameLocation, final PacketReader packetReader) {
		this.saveGameLocation = saveGameLocation;
		this.packetReader = Objects.requireNonNull(packetReader, "packetReader");
	}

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
		final Map<String, SaveObject> characters = CharacterExtractor.extractCharacters(gameObjects);
		final List<JSONObject> deadCompanions =
			CharacterExtractor.extractDeadCompanions(gameObjects, characters);
		final JSONObject inventory = InventoryExtractor.extract(gameObjects, characters);
		final JSONObject abilities = AbilityAndGrimoireExtractor.extractAbilities(save, characters);
		final JSONArray grimoires = AbilityAndGrimoireExtractor.extractGrimoires(gameObjects);
		final JSONObject validation = validate(read);

		return buildJSON(currency, campingSupplies, globals, characters, deadCompanions, inventory
			, abilities, grimoires, validation);
	}

	public static String prettifyItemName (final String baseItem) {
		return InventoryExtractor.prettifyItemName(baseItem);
	}

	static List<String> guidStrings (final CollectionProperty list) {
		return InventoryExtractor.guidStrings(list);
	}

	static JSONArray hirelingsFromTree (final CollectionProperty collection) {
		return StrongholdExtractor.hirelingsFromTree(collection);
	}

	static JSONArray prisonersFromTree (final CollectionProperty collection) {
		return StrongholdExtractor.prisonersFromTree(collection);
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

	private Optional<Integer> extractCampingSupplies (final List<SaveObject> gameObjects) {
		return gameObjects.stream()
			.filter(object -> object.name() != null
				&& object.name().toLowerCase().startsWith("player_"))
			.findFirst()
			.flatMap(player -> player.component("PlayerInventory"))
			.flatMap(inventory -> inventory.getInt("campingSupplies"));
	}

	private static JSONObject globalsToJSON (final SaveObject global) {
		final JSONObject json = new JSONObject();

		for (final String usefulGlobal : Environment.getInstance().config().usefulGlobals()) {
			final Optional<Component> component = global.component(usefulGlobal);

			if (usefulGlobal.equals("GlobalVariables") && component.isPresent()) {
				component.get().dictionary("m_data").ifPresent(dict ->
					json.put("GlobalVariables", CharacterExtractor.dictionaryScalars(dict)));
				continue;
			}

			if (component.isPresent()) {
				json.put(usefulGlobal, CharacterExtractor.componentScalars(component.get()));
			}
		}

		return json;
	}

	private JSONObject validate (final DeserializedPackets read) {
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

	private JSONObject buildJSON (
		final float currency, final Optional<Integer> campingSupplies
		, final Map<String, SaveObject> globals
		, final Map<String, SaveObject> characters, final List<JSONObject> deadCompanions
		, final JSONObject inventory, final JSONObject abilities
		, final JSONArray grimoires, final JSONObject validation) {

		final JSONObject json = new JSONObject();

		json.put("currency", currency);
		campingSupplies.ifPresent(count -> json.put("campingSupplies", count));
		json.put("achievementsDisabled", detectAchievementsDisabled(globals));
		json.put("inventory", inventory);
		json.put("abilities", abilities);
		json.put("stronghold", StrongholdExtractor.extract(globals));
		json.put("grimoires", grimoires);
		json.put("validation", validation);

		final Map<String, JSONObject> jsonGlobals = globals.entrySet().stream()
			.map(entry -> new SimpleEntry<>(entry.getKey(), globalsToJSON(entry.getValue())))
			.collect(Collectors.toMap(Entry::getKey, Entry::getValue));
		json.put("globals", jsonGlobals);

		final JSONObject[] jsonCharacters = characters.entrySet().stream()
			.map(CharacterExtractor::toJSON)
			.filter(Optional::isPresent)
			.map(Optional::get)
			.toArray(JSONObject[]::new);
		final JSONArray charactersArray = new JSONArray(jsonCharacters);
		deadCompanions.forEach(charactersArray::put);
		json.put("characters", charactersArray);
		besides.forEach(json::put);

		return json;
	}

	private static boolean detectAchievementsDisabled (final Map<String, SaveObject> globals) {
		for (final SaveObject global : globals.values()) {
			if (global.component("AchievementTracker")
				.flatMap(c -> c.getBoolean("m_disableAchievements"))
				.orElse(false)) {
				return true;
			}
		}

		return false;
	}

	private static Map<String, SaveObject> extractGlobals (final List<SaveObject> gameObjects) {
		final Map<String, SaveObject> globals = new HashMap<>();
		for (final SaveObject object : gameObjects) {
			if (object.name().startsWith("Global")
				|| object.name().startsWith("InGameGlobal")) {

				globals.put(object.name().replace("(Clone)", ""), object);
			}
		}

		return globals;
	}

	private DeserializedPackets deserialize (final File mobileObjectsFile) throws Unreadable {
		try {
			return packetReader.read(mobileObjectsFile)
				.orElseThrow(() -> new Unreadable(mobileObjectsFile, false));
		} catch (final FileNotFoundException e) {
			throw new Unreadable(mobileObjectsFile, false);
		}
	}
}
