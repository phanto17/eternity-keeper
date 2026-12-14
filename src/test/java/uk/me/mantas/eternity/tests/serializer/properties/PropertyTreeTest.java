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

package uk.me.mantas.eternity.tests.serializer.properties;

import org.junit.Test;
import uk.me.mantas.eternity.serializer.TypePair;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.MultiDimensionalArrayProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.PropertyTree;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.serializer.properties.SingleDimensionalArrayProperty;
import uk.me.mantas.eternity.tests.TestHarness;

import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class PropertyTreeTest extends TestHarness {
	private static SimpleProperty leaf (final String name) {
		final SimpleProperty prop = new SimpleProperty(name, new TypePair(String.class, null));
		prop.value = name;
		prop.obj = name;
		return prop;
	}

	@Test
	public void walksAllFiveCompositePropertyTypesAndSubProperties () {
		final ComplexProperty root = new ComplexProperty("root", new TypePair(Object.class, null));

		final SingleDimensionalArrayProperty arr1 =
			new SingleDimensionalArrayProperty("arr1", new TypePair(Object[].class, null));
		final SimpleProperty arr1Leaf = leaf("arr1Leaf");
		arr1.items.add(arr1Leaf);
		arr1.items.add("non-property-item");

		final MultiDimensionalArrayProperty arr2 =
			new MultiDimensionalArrayProperty("arr2", new TypePair(Object[][].class, null));
		final SimpleProperty arr2Leaf = leaf("arr2Leaf");
		arr2.items.add(new MultiDimensionalArrayProperty.MultiDimensionalArrayItem(
			new int[]{0, 0}, arr2Leaf));

		final CollectionProperty col = new CollectionProperty("col", new TypePair(List.class, null));
		final SimpleProperty capacity = leaf("Capacity");
		final SimpleProperty colItem = leaf("colItem");
		col.properties.add(capacity);
		col.items.add(colItem);

		final DictionaryProperty dict =
			new DictionaryProperty("dict", new TypePair(java.util.Map.class, null));
		final SimpleProperty dictProp = leaf("dictProp");
		final SimpleProperty dictKey = leaf("dictKey");
		final SimpleProperty dictVal = leaf("dictVal");
		dict.properties.add(dictProp);
		dict.items.add(new SimpleEntry<>(dictKey, dictVal));

		root.properties.addAll(Arrays.asList(arr1, arr2, col, dict));

		final List<String> visitedNames = new ArrayList<>();
		PropertyTree.walk(root, p -> {
			if (p instanceof SimpleProperty) {
				visitedNames.add(p.name);
			}
		});

		assertEquals(7, visitedNames.size());
		for (final String expected : new String[]{
			"arr1Leaf", "arr2Leaf", "Capacity", "colItem", "dictProp", "dictKey", "dictVal"}) {
			assertTrue("missing " + expected, visitedNames.contains(expected));
		}
	}

	@Test
	public void handlesCyclesAndSharedNodesWithoutDoubleVisiting () {
		final ComplexProperty a = new ComplexProperty("a", new TypePair(Object.class, null));
		final ComplexProperty b = new ComplexProperty("b", new TypePair(Object.class, null));
		final SimpleProperty shared = leaf("shared");
		a.properties.add(b);
		a.properties.add(shared);
		b.properties.add(a);
		b.properties.add(shared);

		final List<Property> visited = new ArrayList<>();
		PropertyTree.walkAll(Arrays.asList(a, b), visited::add);

		assertEquals(3, visited.size());
	}

	@Test
	public void anyMatchShortCircuitsAndHandlesNull () {
		assertFalse(PropertyTree.anyMatch(null, p -> true));

		final ComplexProperty root = new ComplexProperty("root", new TypePair(Object.class, null));
		root.properties.add(leaf("one"));
		root.properties.add(leaf("target"));
		root.properties.add(leaf("three"));

		assertTrue(PropertyTree.anyMatch(root, p -> "target".equals(p.name)));
		assertFalse(PropertyTree.anyMatch(root, p -> "absent".equals(p.name)));
	}
}
