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
import org.json.JSONException;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.Settings;
import uk.me.mantas.eternity.environment.Environment;
import uk.me.mantas.eternity.game.EternityDateTime;
import uk.me.mantas.eternity.game.EternityTimeInterval;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static uk.me.mantas.eternity.EKUtils.enumConstantName;
import static uk.me.mantas.eternity.EKUtils.extractCharacterName;

/**
 * Extracts character payloads, dead companion resurrection stubs, portraits,
 * and typed scalar maps for {@link SavedGameOpener}.
 */
public final class CharacterExtractor {
	private static final Logger logger = Logger.getLogger(CharacterExtractor.class);

	// Health's own "fill me up" flag: true on a new character, cleared by the
	// first frame that sets health and stamina to their maximum.
	private static final String FULL_HEALTH_ON_LOAD = "m_needs_current_values";

	private static final Set<String> SUPPORTED_CLASS_NAMES = ImmutableSet.copyOf(new String[] {
		"int", "Integer", "float", "Float", "double", "Double", "boolean", "Boolean", "String", "UnsignedInteger"
	});

	private CharacterExtractor () {}

	public static Map<String, SaveObject> extractCharacters (final List<SaveObject> gameObjects) {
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

	/**
	 * Companions who died in-game have no mobile object left in the save —
	 * death is recorded only as a {@code b_X_Dead} global (or orphan parent
	 * references for Zahua). Surface them as synthetic entries so the UI can
	 * offer resurrection.
	 */
	public static List<JSONObject> extractDeadCompanions (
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
	 * The name to show for a dead companion, preferring any leftover copy's
	 * localized {@code CharacterStats.OverrideName} before falling back to the
	 * registry's display name.
	 */
	private static String localizedName (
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

	public static Optional<JSONObject> toJSON (final Entry<String, SaveObject> entry) {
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
			// Keep the save's OverrideName empty so the game chooses its own
			// language on load; resolve the display name independently.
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

		extractComponentScalars(object, "Portrait")
			.ifPresent(paths -> jsonObject.put("portraitPaths", paths));

		extractComponentScalars(object, "Health")
			.map(scalars -> scalars.get(FULL_HEALTH_ON_LOAD))
			.ifPresent(flag ->
				jsonObject.put("health", new JSONObject().put(FULL_HEALTH_ON_LOAD, flag)));

		return Optional.of(jsonObject);
	}

	public static boolean detectCompanion (final SaveObject object) {
		final String objectName = object.name().toLowerCase();
		return objectName.startsWith("companion_") && !objectName.startsWith("companion_generic");
	}

	public static Optional<Map<String, JSONObject>> extractCharacterStats (final SaveObject object) {
		return extractComponentScalars(object, "CharacterStats");
	}

	/** Every scalar on one component, in the {type, value} shape the UI edits. */
	public static Optional<Map<String, JSONObject>> extractComponentScalars (
		final SaveObject object, final String component) {

		return object.component(component).map(CharacterExtractor::componentScalars);
	}

	public static Map<String, JSONObject> componentScalars (final Component component) {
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

	public static Map<String, JSONObject> dictionaryScalars (final DictionaryProperty dict) {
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

	static Map<String, Object> dictionaryValues (final DictionaryProperty dict) {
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

	public static JSONObject recordType (final Object obj) {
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

	public static boolean isSupportedType (final Object obj) {
		final String cls = obj.getClass().getSimpleName();
		return SUPPORTED_CLASS_NAMES.contains(cls) || obj.getClass().isEnum();
	}

	public static String extractName (final SaveObject object) {
		return extractCharacterName(object.name());
	}

	public static boolean detectDead (final SaveObject object) {
		return object.component("Health")
			.flatMap(c -> c.getFloat("CurrentHealth"))
			.map(hp -> hp == 0f)
			.orElse(false);
	}

	public static String extractPortrait (final SaveObject object, final boolean isCompanion) {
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

	static int intStat (final SaveObject object, final String variable) {
		return object.component("CharacterStats")
			.flatMap(stats -> stats.getInt(variable))
			.orElse(0);
	}

	static String characterStat (final SaveObject object, final String variable) {
		return object.component("CharacterStats")
			.flatMap(stats -> stats.get(variable))
			.map(Object::toString)
			.orElse("");
	}

	private static boolean detectInParty (final SaveObject object) {
		return object.component("PartyMemberAI")
			.flatMap(ai -> ai.getBoolean("IsActiveInParty"))
			.orElse(false);
	}

	private static int extractPartySlot (final SaveObject object) {
		return object.component("PartyMemberAI")
			.flatMap(c -> c.getInt("AssignedSlot"))
			.orElse(-1);
	}

	private static int extractLevel (final SaveObject object) {
		return object.component("CharacterStats")
			.flatMap(c -> c.getInt("Level"))
			.orElse(0);
	}

	private static String extractClassName (final SaveObject object) {
		final Optional<Object> cls = object.component("CharacterStats")
			.flatMap(c -> c.get("CharacterClass"));

		// Unknown enum values deserialize to their raw Integer.
		return cls.filter(v -> v.getClass().isEnum())
			.map(v -> ((Enum<?>) v).name())
			.orElse("Unknown");
	}

	private static String portraitFromSubPath (final Optional<String> portraitSubPath) {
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
}
