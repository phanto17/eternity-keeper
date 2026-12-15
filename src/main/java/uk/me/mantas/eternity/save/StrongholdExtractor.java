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
import uk.me.mantas.eternity.game.DatabaseString;
import uk.me.mantas.eternity.game.StrongholdUpgrade;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.WireSchema;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Extracts Caed Nua stronghold state, upgrade catalog metadata, hirelings, and
 * prisoners for {@link SavedGameOpener} and {@link SaveComparison}.
 */
final class StrongholdExtractor {
	// Stronghold scalars the editor exposes. Prestige and Security are plain
	// persisted numbers the game only adjusts on upgrade build / hireling hire.
	private static final String[] STRONGHOLD_SCALARS = {
		"Prestige", "Security", "AvailableTurns", "m_currentTurn", "m_Debt"
		, "BonusTurnMoney", "UnviewedEventCount"};

	private static final Pattern PREFIX_B = Pattern.compile("(?i)^b_");
	private static final Pattern SUFFIX_ROLE = Pattern.compile("(?i)_(hireling|prisoner)$");

	private StrongholdExtractor () {}

	static JSONObject extract (final Map<String, SaveObject> globals) {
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
				&& WireSchema.STRONGHOLD_GUEST_HIRELING.equals(hireling.type.schemaKey));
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

	private static String nameFromGlobal (final String global) {
		final String withoutPrefix = PREFIX_B.matcher(global).replaceFirst("");
		final String name = SUFFIX_ROLE.matcher(withoutPrefix).replaceFirst("");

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

	private static boolean boolField (final ComplexProperty owner, final String name) {
		return Property.find(owner, name)
			.filter(p -> p instanceof SimpleProperty)
			.map(p -> Boolean.TRUE.equals(((SimpleProperty) p).value))
			.orElse(false);
	}
}
