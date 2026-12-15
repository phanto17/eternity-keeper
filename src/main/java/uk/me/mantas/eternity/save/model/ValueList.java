/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2026 the authors.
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

import uk.me.mantas.eternity.serializer.TypePair;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Typed view over a {@link CollectionProperty} holding simple scalar values
 * (strings, enums, numbers) that keeps its {@code Capacity} invariant in sync
 * on every addition (invariant 5).
 */
public final class ValueList {
	private final CollectionProperty list;

	private ValueList (final CollectionProperty list) {
		this.list = Objects.requireNonNull(list, "list");
	}

	public static ValueList of (final CollectionProperty list) {
		return new ValueList(list);
	}

	public CollectionProperty property () {
		return list;
	}

	public int size () {
		return list.items.size();
	}

	/** All non-null scalar values in list order. */
	public List<Object> values () {
		final List<Object> out = new ArrayList<>(list.items.size());
		for (final Property item : list.items) {
			if (item instanceof SimpleProperty && ((SimpleProperty) item).value != null) {
				out.add(((SimpleProperty) item).value);
			}
		}

		return out;
	}

	/** All non-null string values in list order. */
	public List<String> strings () {
		final List<String> out = new ArrayList<>(list.items.size());
		for (final Property item : list.items) {
			if (item instanceof SimpleProperty && ((SimpleProperty) item).value != null) {
				out.add(((SimpleProperty) item).value.toString());
			}
		}

		return out;
	}

	/** Appends a scalar item and raises {@code Capacity} if needed. */
	public void add (final Class<?> javaType, final String cSharpType, final Object value) {
		final SimpleProperty item = new SimpleProperty(null, new TypePair(javaType, cSharpType));
		item.value = value;
		item.obj = value;
		list.items.add(item);
		GuidList.fitCapacity(list);
	}

	/** Removes items whose scalar value matches {@code predicate}. */
	public boolean removeIf (final Predicate<Object> predicate) {
		return list.items.removeIf(item ->
			item instanceof SimpleProperty && predicate.test(((SimpleProperty) item).value));
	}

	public void clear () {
		list.items.clear();
	}
}
