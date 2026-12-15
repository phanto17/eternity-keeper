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
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;

/**
 * Extracts per-character abilities, talents, progression table names, and
 * grimoire spell lists for {@link SavedGameOpener}.
 */
final class AbilityAndGrimoireExtractor {
	private AbilityAndGrimoireExtractor () {}

	static JSONObject extractAbilities (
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

			final String characterClass = CharacterExtractor.characterStat(object, "CharacterClass");
			characterJson.put("characterClass", characterClass);
			characterJson.put("characterSubrace",
				CharacterExtractor.characterStat(object, "CharacterSubrace"));
			characterJson.put("level", CharacterExtractor.intStat(object, "Level"));
			characterJson.put("isPlayer",
				object.name() != null && object.name().toLowerCase().startsWith("player_"));

			final JSONArray owned = new JSONArray();
			final Map<String, SaveObject> charAbilities = object.name() == null
				? Collections.emptyMap()
				: ownedByParent.getOrDefault(object.name(), Collections.emptyMap());
			for (final Entry<String, SaveObject> ability : charAbilities.entrySet()) {
				owned.put(abilityToJSON(ability.getKey(), ability.getValue()));
			}

			characterJson.put("abilities", owned);
			characterJson.put("talents", talentsToJSON(object));
			characterJson.put("progressionTable", progressionTableFor(object));

			charactersJson.put(characterJson);
		}

		return abilities;
	}

	/**
	 * Every grimoire item in the save and the spell prefabs in its
	 * {@code SerializedSpellNames} list.
	 */
	static JSONArray extractGrimoires (final List<SaveObject> gameObjects) {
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

	private static JSONObject spellToJSON (final AbilityCatalog catalog, final String prefab) {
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

	private static JSONObject abilityToJSON (final String guid, final SaveObject object) {
		final JSONObject json = new JSONObject();
		final String prefab = object.name() == null
			? "" : object.name().replace("(Clone)", "").trim();

		json.put("guid", guid);
		json.put("prefab", prefab);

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

	private static JSONArray talentsToJSON (final SaveObject object) {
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

	private static String progressionTableFor (final SaveObject object) {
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

	// Records only the icon file name (never its bytes) to stay well within the
	// JCEF bridge reply size ceiling; BrowseAbilities fetches visible icons on demand.
	private static void decorateWithAbilityCatalog (final JSONObject json, final String prefab) {
		final Optional<AbilityCatalog.Entry> entry = AbilityCatalog.getInstance().lookup(prefab);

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
}
