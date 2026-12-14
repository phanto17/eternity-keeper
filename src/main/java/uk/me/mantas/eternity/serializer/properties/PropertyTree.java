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

package uk.me.mantas.eternity.serializer.properties;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Iterative, cycle-safe traversal over a SharpSerializer {@link Property}
 * graph. Every composite subtype ({@link SingleDimensionalArrayProperty},
 * {@link MultiDimensionalArrayProperty}, {@link CollectionProperty},
 * {@link DictionaryProperty}, and {@link ComplexProperty}) is walked, using an
 * identity visited set so shared flat-copied stubs and cyclic graphs are
 * visited once without risking stack overflow.
 */
public final class PropertyTree {
	private PropertyTree () {}

	/** Visits {@code root} and every reachable child {@link Property} once. */
	public static void walk (final Property root, final Consumer<Property> visitor) {
		if (root == null) {
			return;
		}

		final Set<Property> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		walkFrom(root, visited, property -> {
			visitor.accept(property);
			return false;
		});
	}

	/**
	 * Visits every reachable {@link Property} across {@code roots}, sharing
	 * one identity visited set so nodes shared across roots are visited once.
	 */
	public static void walkAll (
		final Collection<? extends Property> roots, final Consumer<Property> visitor) {

		if (roots == null || roots.isEmpty()) {
			return;
		}

		final Set<Property> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		for (final Property root : roots) {
			if (root != null) {
				walkFrom(root, visited, property -> {
					visitor.accept(property);
					return false;
				});
			}
		}
	}

	/** Whether any reachable {@link Property} under {@code root} satisfies {@code predicate}. */
	public static boolean anyMatch (final Property root, final Predicate<Property> predicate) {
		if (root == null) {
			return false;
		}

		final Set<Property> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		return walkFrom(root, visited, predicate);
	}

	/**
	 * Visits every reachable {@link Property} under {@code root} together with
	 * a stable logical path derived from component {@code TypeString},
	 * dictionary keys, and property names (without numeric list indices so
	 * removing a list entry never shifts another entry's path).
	 */
	public static void walkWithPath (
		final Property root, final BiConsumer<String, Property> visitor) {

		if (root == null) {
			return;
		}

		final Set<Property> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		final Deque<PathNode> pending = new ArrayDeque<>();
		pending.push(new PathNode("", root));

		while (!pending.isEmpty()) {
			final PathNode current = pending.pop();
			final Property property = current.property;
			if (property == null || !visited.add(property)) {
				continue;
			}

			final String path = current.path;
			visitor.accept(path, property);

			if (property instanceof SingleDimensionalArrayProperty) {
				final boolean isComponents = "ComponentPackets".equals(property.name);
				for (final Object item : ((SingleDimensionalArrayProperty) property).items) {
					if (item instanceof Property) {
						final Property child = (Property) item;
						final String childPath = isComponents
							? join(path, typeStringOf(child))
							: path;

						pending.push(new PathNode(childPath, child));
					}
				}
			}

			if (property instanceof MultiDimensionalArrayProperty) {
				for (final MultiDimensionalArrayProperty.MultiDimensionalArrayItem item
					: ((MultiDimensionalArrayProperty) property).items) {

					if (item != null && item.value != null) {
						pending.push(new PathNode(path, item.value));
					}
				}
			}

			if (property instanceof CollectionProperty) {
				for (final Property item : ((CollectionProperty) property).items) {
					if (item != null) {
						pending.push(new PathNode(path, item));
					}
				}
			}

			if (property instanceof DictionaryProperty) {
				for (final Map.Entry<Property, Property> entry : ((DictionaryProperty) property).items) {
					if (entry != null) {
						final String keyText = entry.getKey() instanceof SimpleProperty
							&& entry.getKey().obj != null
							? String.valueOf(entry.getKey().obj) : "";
						final String entryPath = join(path, keyText);
						if (entry.getKey() != null) {
							pending.push(new PathNode(entryPath, entry.getKey()));
						}

						if (entry.getValue() != null) {
							pending.push(new PathNode(entryPath, entry.getValue()));
						}
					}
				}
			}

			if (property instanceof ComplexProperty) {
				for (final Property sub : ((ComplexProperty) property).properties) {
					if (sub != null) {
						final String subPath = ("ComponentPackets".equals(sub.name)
							|| "Variables".equals(sub.name))
							? path
							: join(path, sub.name);

						pending.push(new PathNode(subPath, sub));
					}
				}
			}
		}
	}

	private static final class PathNode {
		final String path;
		final Property property;

		PathNode (final String path, final Property property) {
			this.path = path;
			this.property = property;
		}
	}

	private static String join (final String prefix, final String segment) {
		if (segment == null || segment.isEmpty()) {
			return prefix;
		}

		return prefix.isEmpty() ? segment : prefix + "." + segment;
	}

	private static String typeStringOf (final Property component) {
		if (component instanceof ComplexProperty) {
			for (final Property sub : ((ComplexProperty) component).properties) {
				if (sub instanceof SimpleProperty && "TypeString".equals(sub.name) && sub.obj != null) {
					return String.valueOf(sub.obj);
				}
			}
		}

		return "";
	}

	private static boolean walkFrom (
		final Property root
		, final Set<Property> visited
		, final Predicate<Property> stopWhen) {

		final Deque<Property> pending = new ArrayDeque<>();
		pending.push(root);

		while (!pending.isEmpty()) {
			final Property property = pending.pop();
			if (property == null || !visited.add(property)) {
				continue;
			}

			if (stopWhen.test(property)) {
				return true;
			}

			if (property instanceof SingleDimensionalArrayProperty) {
				for (final Object item : ((SingleDimensionalArrayProperty) property).items) {
					if (item instanceof Property) {
						pending.push((Property) item);
					}
				}
			}

			if (property instanceof MultiDimensionalArrayProperty) {
				for (final MultiDimensionalArrayProperty.MultiDimensionalArrayItem item
					: ((MultiDimensionalArrayProperty) property).items) {

					if (item != null && item.value != null) {
						pending.push(item.value);
					}
				}
			}

			if (property instanceof CollectionProperty) {
				for (final Property item : ((CollectionProperty) property).items) {
					if (item != null) {
						pending.push(item);
					}
				}
			}

			if (property instanceof DictionaryProperty) {
				for (final Map.Entry<Property, Property> entry : ((DictionaryProperty) property).items) {
					if (entry != null) {
						if (entry.getKey() != null) {
							pending.push(entry.getKey());
						}

						if (entry.getValue() != null) {
							pending.push(entry.getValue());
						}
					}
				}
			}

			// CollectionProperty and DictionaryProperty extend ComplexProperty,
			// so this also visits their sub-properties (such as Capacity).
			if (property instanceof ComplexProperty) {
				for (final Property sub : ((ComplexProperty) property).properties) {
					if (sub != null) {
						pending.push(sub);
					}
				}
			}
		}

		return false;
	}
}
