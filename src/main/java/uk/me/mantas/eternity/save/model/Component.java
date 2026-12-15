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

package uk.me.mantas.eternity.save.model;

import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.serializer.properties.SingleDimensionalArrayProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * One component of a game object (a ComponentPersistencePacket): its
 * {@code TypeString} and its {@code Variables}.
 */
public final class Component {
	private final SaveObject owner;
	private final ComplexProperty component;

	Component (final SaveObject owner, final ComplexProperty component) {
		this.owner = owner;
		this.component = component;
	}

	/** The component in the tree, for what the model does not cover yet. */
	public ComplexProperty property () {
		return component;
	}

	public SaveObject owner () {
		return owner;
	}

	public String type () {
		return Property.find(component, "TypeString")
			.filter(type -> type instanceof SimpleProperty)
			.map(type -> String.valueOf(((SimpleProperty) type).value))
			.orElse(null);
	}

	/** A variable as it is in the tree (following any reference target). */
	public Optional<Property> variable (final String name) {
		return variables()
			.flatMap(variables -> variables.findEntry(name))
			.map(Property::resolve);
	}

	/** All variables in dictionary order, with de-duplicated references resolved. */
	public Map<String, Property> entries () {
		final Optional<DictionaryProperty> dict = variables();
		if (!dict.isPresent()) {
			return Collections.emptyMap();
		}

		final Map<String, Property> result = new LinkedHashMap<>(dict.get().items.size());
		for (final Map.Entry<Property, Property> entry : dict.get().items) {
			if (entry == null || !(entry.getKey() instanceof SimpleProperty)) {
				continue;
			}

			final Object key = ((SimpleProperty) entry.getKey()).value;
			if (key != null) {
				result.put(key.toString(), Property.resolve(entry.getValue()));
			}
		}

		return result;
	}

	/** A variable that is a plain value. */
	public Optional<Object> get (final String name) {
		return variable(name)
			.filter(value -> value instanceof SimpleProperty)
			.map(value -> ((SimpleProperty) value).value);
	}

	public Optional<String> getString (final String name) {
		return get(name).filter(v -> v instanceof String).map(v -> (String) v);
	}

	public Optional<Integer> getInt (final String name) {
		return get(name).filter(v -> v instanceof Integer).map(v -> (Integer) v);
	}

	public Optional<Float> getFloat (final String name) {
		return get(name).filter(v -> v instanceof Number).map(v -> ((Number) v).floatValue());
	}

	public Optional<Boolean> getBoolean (final String name) {
		return get(name).filter(v -> v instanceof Boolean).map(v -> (Boolean) v);
	}

	/** Reads a {@code byte[]} variable (e.g. {@code SerializedQuestData}). */
	public Optional<byte[]> getBytes (final String name) {
		return variable(name)
			.filter(v -> v instanceof SingleDimensionalArrayProperty)
			.map(v -> {
				final SingleDimensionalArrayProperty array = (SingleDimensionalArrayProperty) v;
				final byte[] bytes = new byte[array.items.size()];
				for (int i = 0; i < array.items.size(); i++) {
					final Object item = array.items.get(i);
					if (item instanceof SimpleProperty && ((SimpleProperty) item).value instanceof Number) {
						bytes[i] = ((Number) ((SimpleProperty) item).value).byteValue();
					} else {
						return null;
					}
				}
				return bytes;
			});
	}

	/** Reads a {@code CurrencyValue} struct's numeric {@code v} field. */
	public Optional<Float> currencyValue (final String name) {
		return variable(name)
			.flatMap(prop -> Property.find(prop, "v"))
			.filter(v -> v instanceof SimpleProperty && ((SimpleProperty) v).value instanceof Number)
			.map(v -> ((Number) ((SimpleProperty) v).value).floatValue());
	}

	/** Reads an {@code EternityDateTime} or {@code EternityTimeInterval} seconds value. */
	public Optional<Integer> totalSeconds (final String name) {
		return variable(name)
			.flatMap(prop -> {
				final Optional<Property> total = Property.find(prop, "TotalSeconds");
				return total.isPresent() ? total : Property.find(prop, "SerializedSeconds");
			})
			.filter(v -> v instanceof SimpleProperty && ((SimpleProperty) v).value instanceof Number)
			.map(v -> ((Number) ((SimpleProperty) v).value).intValue());
	}

	/** A dictionary variable (e.g. GlobalVariables' {@code m_data}). */
	public Optional<DictionaryProperty> dictionary (final String name) {
		return variable(name)
			.filter(v -> v instanceof DictionaryProperty)
			.map(v -> (DictionaryProperty) v);
	}

	/** A collection variable. */
	public Optional<CollectionProperty> collection (final String name) {
		return variable(name)
			.filter(v -> v instanceof CollectionProperty)
			.map(v -> (CollectionProperty) v);
	}

	/** A typed scalar list variable maintaining {@code Capacity} on additions. */
	public Optional<ValueList> valueList (final String name) {
		return collection(name).map(ValueList::of);
	}

	/**
	 * Writes a variable the component holds, as the type it holds.
	 *
	 * @throws WriteRefusedException when there is no such variable, it is not
	 *         a plain value, or the value cannot be its type; nothing is
	 *         changed
	 */
	public void set (final String name, final Object value) throws WriteRefusedException {
		final Optional<Property> found = variable(name);
		if (!found.isPresent() || !(found.get() instanceof SimpleProperty)) {
			throw new WriteRefusedException(
				describe() + " has no '" + name + "' to set. Nothing was changed.");
		}

		TypedValue.write((SimpleProperty) found.get(), value, describe() + "'s " + name);
	}

	/** A list of GUIDs the component holds: its SerializedItemList, its equipment slots. */
	public Optional<GuidList> guidList (final String name) {
		return GuidList.of(describe() + "'s " + name, variable(name));
	}

	/** What the component holds, when it is a container: a pack, the stash, a store. */
	public Optional<ItemContainer> itemContainer () {
		return ItemContainer.of(this);
	}

	Optional<DictionaryProperty> variables () {
		return Property.find(component, "Variables")
			.filter(variables -> variables instanceof DictionaryProperty)
			.map(variables -> (DictionaryProperty) variables);
	}

	private String describe () {
		return owner.describe() + "'s " + type();
	}
}
