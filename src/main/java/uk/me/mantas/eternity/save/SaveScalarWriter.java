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
import uk.me.mantas.eternity.game.EternityDateTime;
import uk.me.mantas.eternity.game.EternityTimeInterval;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.save.model.TypedValue;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Applies scalar edits (currency, camping supplies, globals, character stats,
 * portrait paths, and heal flags) onto a save's {@link SaveModel} property
 * tree, keeping exact C# type fidelity (invariant 2).
 */
public final class SaveScalarWriter {
	private static final Logger logger = Logger.getLogger(SaveScalarWriter.class);

	private SaveScalarWriter () {}

	/**
	 * Reads {@code MobileObjects.save} from {@code saveDirectory}, applies
	 * every scalar edit in {@code command}, and atomically replaces the file.
	 *
	 * @return the packets as written, for downstream metadata derivation
	 */
	public static List<Property> write (final File saveDirectory, final SaveWriteCommand command)
		throws IOException, ChangesSaver.DeserializationException {

		final File mobileObjectsFile = new File(saveDirectory, "MobileObjects.save");
		if (!mobileObjectsFile.exists()) {
			logger.error("MobileObjects.save not found in %s.%n", saveDirectory.getAbsolutePath());
			throw new FileNotFoundException(
				"MobileObjects.save not found in " + saveDirectory.getAbsolutePath());
		}

		logger.info("Updating mobile objects in: %s%n", mobileObjectsFile.getAbsolutePath());
		final Optional<DeserializedPackets> deserialized =
			new PacketDeserializer(mobileObjectsFile).deserialize();

		if (!deserialized.isPresent()) {
			throw new ChangesSaver.DeserializationException();
		}

		final List<Property> packets = deserialized.get().getPackets();
		apply(SaveModel.of(packets), command);
		deserialized.get().replace(mobileObjectsFile);
		return packets;
	}

	/** Applies every scalar edit in {@code command} to {@code save} in memory. */
	public static void apply (final SaveModel save, final SaveWriteCommand command)
		throws WriteRefusedException {

		final Optional<SaveObject> player = save.player();
		if (player.isPresent()) {
			updateCurrency(player.get(), (float) command.getCurrency());

			// Absent when the save records none, and from any request made
			// before the party dialog could change it.
			if (command.getCampingSupplies() != null) {
				updateCampingSupplies(player.get(), command.getCampingSupplies());
			}
		}

		final Optional<SaveObject> worldGlobal = save.worldGlobal();
		if (worldGlobal.isPresent()) {
			updateGlobal(worldGlobal.get(), command.getGlobals().get("Global"));
		}

		final Optional<SaveObject> inGameGlobal = save.inGameGlobal();
		if (inGameGlobal.isPresent()) {
			updateGlobal(inGameGlobal.get(), command.getGlobals().get("InGameGlobal"));
		}

		final Map<String, SaveWriteCommand.CharacterUpdate> charactersByGuid = command.getCharacters();
		for (final SaveObject object : save.objects()) {
			final SaveWriteCommand.CharacterUpdate character =
				object.id() != null ? charactersByGuid.get(object.id()) : null;

			if (character != null) {
				updateComponent(object, "CharacterStats", character.getStats());

				// A portrait is two plain strings on a different component, so
				// it rides the same scalar path rather than needing its own
				// write tier. Absent when the character has no Portrait at all.
				final Map<String, String> portraitPaths = character.getPortraitPaths();
				if (!portraitPaths.isEmpty()) {
					updateComponent(object, "Portrait", portraitPaths);
				}

				// A heal is the game's own flag for a full refill on the first
				// frame after the load, on the Health component.
				final Map<String, String> health = character.getHealth();
				if (!health.isEmpty()) {
					updateComponent(object, "Health", health);
				}
			}
		}
	}

	/**
	 * The main character's name as the save now holds it: the {@code Player_}
	 * object's {@code CharacterStats.OverrideName}, read from the tree.
	 */
	public static Optional<String> mainCharacterName (final List<Property> packets) {
		return SaveModel.of(packets).player()
			.flatMap(player -> player.component("CharacterStats"))
			.flatMap(stats -> stats.get("OverrideName"))
			.filter(value -> value instanceof String && !((String) value).trim().isEmpty())
			.map(String.class::cast);
	}

	private static void updateCurrency (final SaveObject player, final float currency) {
		final Optional<Property> currencyValue = player.component("PlayerInventory")
			.flatMap(inventory -> inventory.variable("currencyTotalValue"));

		if (!currencyValue.isPresent()) {
			logger.error("Unable to navigate property structure when updating currency!%n");
			return;
		}

		Property.update(currencyValue.get(), "v", currency);
	}

	private static void updateCampingSupplies (final SaveObject player, final int count) {
		final Optional<Property> supplies = player.component("PlayerInventory")
			.flatMap(inventory -> inventory.variable("campingSupplies"));

		if (!supplies.isPresent()) {
			logger.error("Unable to find campingSupplies when updating the player's inventory!%n");
			return;
		}

		// An int in the save: anything else would be written as the wrong type.
		Property.update(supplies.get(), Integer.valueOf(Math.max(0, count)));
	}

	private static void updateGlobal (
		final SaveObject global
		, final Map<String, Map<String, String>> updates) throws WriteRefusedException {

		if (updates == null) {
			return;
		}

		for (final Map.Entry<String, Map<String, String>> entry : updates.entrySet()) {
			final String updateKey = entry.getKey();
			final Optional<Component> component = global.component(updateKey);

			if (!component.isPresent()) {
				logger.error(
					"Client tried to update global ComponentPacket '%s' "
						+ "which did not exist in the saved data.%n",
					updateKey);
				continue;
			}

			final Optional<DictionaryProperty> variables =
				component.get().property().findProperty("Variables");

			if (!variables.isPresent()) {
				logger.error(
					"Invalid ComponentPersistencePacket detected in ComponentPackets "
						+ "list when navigating globals.%n");
				continue;
			}

			if ("GlobalVariables".equals(component.get().type())) {
				updateHashtable(variables.get(), entry.getValue());
			} else {
				updateVariables(variables.get(), entry.getValue());
			}
		}
	}

	/** Writes a set of scalars onto one named component of a game object. */
	private static void updateComponent (
		final SaveObject object
		, final String component
		, final Map<String, String> updates) throws WriteRefusedException {

		final Optional<DictionaryProperty> variables = object.component(component)
			.flatMap(found -> found.property().findProperty("Variables"));

		if (!variables.isPresent()) {
			logger.error(
				"Unable to navigate property structure when updating %s!%n", component);
			return;
		}

		updateVariables(variables.get(), updates);
	}

	public static void updateVariables (
		final DictionaryProperty variables
		, final Map<String, String> updates) throws WriteRefusedException {

		for (final Map.Entry<String, String> update : updates.entrySet()) {
			final String updateKey = update.getKey();
			final String newValue = update.getValue();
			final Optional<Property> savedValue = variables.findEntry(updateKey);

			if (!savedValue.isPresent()) {
				logger.error(
					"Wanted to update ComponentPacket variable %s but "
						+ "could not find it in saved data.%n",
					updateKey);
				continue;
			}

			// A value that is not the type the save holds stops the Save: it
			// used to be skipped, or for an enum replaced by the first one.
			try {
				updateValue(savedValue.get(), newValue);
			} catch (final WriteRefusedException refused) {
				throw new WriteRefusedException(
					updateKey + ": " + refused.getMessage() + " Nothing was saved.");
			}
		}
	}

	private static void updateHashtable (
		final DictionaryProperty variables
		, final Map<String, String> updates) throws WriteRefusedException {

		final Optional<DictionaryProperty> data = variables.findEntry("m_data");
		if (!data.isPresent()) {
			logger.error(
				"Tried to update a Hashtable property that "
					+ "did not contain an 'm_data' Hashtable.%n");
			return;
		}

		updateVariables(data.get(), updates);
	}

	public static void updateValue (final Property property, final String val)
		throws WriteRefusedException {

		final Property resolved = Property.resolve(property);
		if (resolved instanceof SimpleProperty) {
			final SimpleProperty simple = (SimpleProperty) resolved;
			final Object current = simple.value != null ? simple.value : simple.obj;
			final Object typedValue = TypedValue.from(current, val);
			Property.update(simple, typedValue);
		} else if (resolved instanceof ComplexProperty) {
			final ComplexProperty complex = (ComplexProperty) resolved;
			if (complex.reference != null && !complex.reference.isProcessed && complex.reference.target == null) {
				logger.error("ComplexProperty was a reference that could not be followed.%n");
				return;
			}
			final Object typedValue = TypedValue.fromComplex(complex, val);
			updateComplexProperty(complex, typedValue);
		} else {
			logger.error(
				"Unable to update a property that is not SimpleProperty or ComplexProperty.%n");
		}
	}

	private static void updateComplexProperty (final ComplexProperty property, final Object field) {
		final Class<?> type = property.type != null ? property.type.type : null;
		if (type == EternityDateTime.class) {
			Property.update(property, "TotalSeconds", field);
		} else if (type == EternityTimeInterval.class) {
			Property.update(property, "SerializedSeconds", field);
		} else {
			logger.error(
				"Tried to update unsupported object of type '%s'.",
				type != null ? type.getSimpleName() : "unknown");
		}
	}
}
