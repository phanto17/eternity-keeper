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


package uk.me.mantas.eternity.serializer;

import com.google.common.primitives.UnsignedInteger;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.PropertyTree;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.serializer.properties.SingleDimensionalArrayProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What a packet file must not contradict about itself, read directly off the
 * property tree the serializer writes.
 *
 * <p>This is the single validator for both reading (the validation strip shown
 * when a save is opened) and writing ({@link DeserializedPackets#checkWritable}).
 * Reading the property tree directly ensures every edit — which mutates the
 * tree without updating mirror POJOs — is judged against the exact bytes the
 * serializer is about to write:
 *
 * <ul>
 *   <li>The leading object count agrees with the packet list (invariant 5).</li>
 *   <li>No two objects share an ObjectID.</li>
 *   <li>Each object's {@code InstanceID.Guid} matches its own ObjectID.</li>
 *   <li>{@code ItemList} and {@code SerializedItemList} have the same length
 *       (invariant 6).</li>
 *   <li>Every carried, worn, or equipped weapon GUID names an object in the
 *       file.</li>
 *   <li>Every {@code SimpleProperty} value fits its declared type (invariant 2).
 *       An enum may hold its plain integer so unknown constants round-trip.</li>
 *   <li>Every {@code CollectionProperty}'s {@code Capacity} is at least its
 *       item count.</li>
 *   <li>A file cut short reports {@link Kind#SHORT_READ} once rather than a
 *       misleading count mismatch.</li>
 * </ul>
 *
 * <p>Each breach carries a stable {@link Breach#signature}, identical before
 * and after an edit, so a writer refuses only what an edit newly broke. Real
 * saves can carry pre-existing oddities (such as store lists naming items with
 * no standalone packet), which belong to the save rather than the edit.
 */
public final class PacketInvariants {
	/** Category of invariant breach, shared with the UI validation strip. */
	public enum Kind {
		DUPLICATE_OBJECT_ID
		, INSTANCE_ID_MISMATCH
		, ITEM_LIST_LENGTH
		, UNRESOLVED_ITEM
		, UNRESOLVED_EQUIPMENT
		, OBJECT_COUNT
		, SHORT_READ
		, TYPE_MISMATCH
		, LIST_CAPACITY
	}

	/** One thing a file contradicts about itself. */
	public static final class Breach {
		public final Kind kind;
		/** The object it is about, or empty for a whole-file problem. */
		public final String objectName;
		public final String objectID;
		/** The same for the same problem, found before an edit or after it. */
		public final String signature;
		/** In words for the user, relative to {@link #objectName} when set. */
		public final String detail;

		Breach (
			final Kind kind
			, final String objectName
			, final String objectID
			, final String signature
			, final String detail) {

			this.kind = kind;
			this.objectName = objectName == null ? "" : objectName;
			this.objectID = objectID == null ? "" : objectID;
			this.signature = signature;
			this.detail = detail;
		}

		/** Full single-line description including the object name when present. */
		public String describe () {
			if (!objectName.isEmpty()) {
				return objectName + ": " + detail;
			}

			if (!objectID.isEmpty() && kind != Kind.DUPLICATE_OBJECT_ID) {
				return objectID + ": " + detail;
			}

			return detail;
		}

		@Override
		public String toString () {
			return objectName.isEmpty()
				? String.format("%s: %s", kind, detail)
				: String.format("%s (%s): %s", kind, objectName, detail);
		}
	}

	private static final String[] WORN = {"EquipmentSetSerialized", "WeaponSetsSerialized"};

	private PacketInvariants () {}

	/** A file that gave back fewer objects than its count promised, or nothing. */
	public static Optional<Breach> shortRead (final DeserializedPackets packets) {
		return packets == null
			? Optional.empty()
			: packets.shortRead().map(read -> new Breach(Kind.SHORT_READ, "", "", "SHORT_READ"
				, String.format(
					"only %d of the %d objects in %s could be read, so the editor will "
						+ "not write this save: the rest would be lost"
					, read.read, read.declared, read.file)));
	}

	/**
	 * Everything a deserialized file contradicts, including a short read. A
	 * short read is reported once as {@link Kind#SHORT_READ} rather than a
	 * second time as {@link Kind#OBJECT_COUNT}.
	 */
	public static List<Breach> check (final DeserializedPackets packets) {
		if (packets == null) {
			return Collections.emptyList();
		}

		final List<Breach> breaches = new ArrayList<>();
		shortRead(packets).ifPresent(breaches::add);
		breaches.addAll(check(packets.getPackets(), breaches.isEmpty() ? packets.getCount() : null));
		return breaches;
	}

	/** Everything {@code packets}, with {@code count} leading them, contradicts. */
	public static List<Breach> check (final List<Property> packets, final SimpleProperty count) {
		final List<Breach> breaches = new ArrayList<>();
		if (packets == null) {
			return breaches;
		}

		if (count != null && count.obj instanceof Number
			&& ((Number) count.obj).intValue() != packets.size()) {

			breaches.add(new Breach(Kind.OBJECT_COUNT, "", "", "COUNT", String.format(
				"the file says it holds %d objects and carries %d, so every read stops early"
				, ((Number) count.obj).intValue(), packets.size())));
		}

		final List<ComplexProperty> objects = new ArrayList<>();
		final Map<String, Integer> ids = new LinkedHashMap<>();
		for (final Property property : packets) {
			if (!(property instanceof ComplexProperty)) {
				continue;
			}

			final ComplexProperty packet = (ComplexProperty) property;
			objects.add(packet);
			final String id = text(packet, "ObjectID");
			if (!id.isEmpty()) {
				ids.merge(key(id), 1, Integer::sum);
			}
		}

		for (final Map.Entry<String, Integer> id : ids.entrySet()) {
			if (id.getValue() > 1) {
				breaches.add(new Breach(Kind.DUPLICATE_OBJECT_ID, "", id.getKey()
					, "DUPLICATE|" + id.getKey()
					, String.format("%d objects share the ID %s, and the game drops all of them"
						, id.getValue(), id.getKey())));
			}
		}

		for (final ComplexProperty packet : objects) {
			checkComponents(packet, ids, breaches);
			checkTypesAndCapacities(packet, breaches);
		}

		return breaches;
	}

	private static void checkComponents (
		final ComplexProperty packet, final Map<String, Integer> ids, final List<Breach> breaches) {

		final String objectID = text(packet, "ObjectID");
		final String objectName = text(packet, "ObjectName");
		final String id = key(objectID);
		final Optional<SingleDimensionalArrayProperty> components =
			packet.findProperty("ComponentPackets");

		if (!components.isPresent()) {
			return;
		}

		for (final Object item : components.get().items) {
			if (!(item instanceof ComplexProperty)) {
				continue;
			}

			final ComplexProperty component = (ComplexProperty) item;
			final String type = text(component, "TypeString");
			final Optional<DictionaryProperty> variables = component.findProperty("Variables");
			if (!variables.isPresent()) {
				continue;
			}

			if ("InstanceID".equalsIgnoreCase(type)) {
				final Optional<Property> guid = variables.get().findEntry("Guid");
				if (guid.isPresent() && guid.get() instanceof SimpleProperty
					&& ((SimpleProperty) guid.get()).obj != null) {

					final String value = String.valueOf(((SimpleProperty) guid.get()).obj);
					if (!key(value).equals(id)) {
						breaches.add(new Breach(Kind.INSTANCE_ID_MISMATCH, objectName, objectID
							, "INSTANCE|" + id
							, String.format("its InstanceID is %s rather than its own ID, and the "
								+ "game loads it by that and loses it", value)));
					}
				}
			}

			final Optional<Property> items = variables.get().findEntry("ItemList");
			final Optional<Property> guids = variables.get().findEntry("SerializedItemList");
			if (items.isPresent() && guids.isPresent()
				&& size(items.get()) >= 0 && size(guids.get()) >= 0
				&& size(items.get()) != size(guids.get())) {

				breaches.add(new Breach(Kind.ITEM_LIST_LENGTH, objectName, objectID
					, "LENGTH|" + id + "|" + type
					, String.format("%s holds %d items but %d item IDs, and the two lists pair up "
						+ "by place", type, size(items.get()), size(guids.get()))));
			}

			if (guids.isPresent()) {
				for (final String guid : guids(guids.get())) {
					if (!ids.containsKey(key(guid))) {
						breaches.add(new Breach(Kind.UNRESOLVED_ITEM, objectName, objectID
							, "ITEM|" + id + "|" + type + "|" + key(guid)
							, String.format("%s carries item %s, which has no object of its own, "
								+ "so the game drops it", type, key(guid))));
					}
				}
			}

			for (final String slots : WORN) {
				final Optional<Property> worn = variables.get().findEntry(slots);
				if (!worn.isPresent()) {
					continue;
				}

				for (final String guid : guids(worn.get())) {
					if (!ids.containsKey(key(guid))) {
						breaches.add(new Breach(Kind.UNRESOLVED_EQUIPMENT, objectName, objectID
							, "WORN|" + id + "|" + slots + "|" + key(guid)
							, String.format("%s item %s, which has no object of its own"
								, slots.startsWith("Weapon") ? "holds" : "wears", key(guid))));
					}
				}
			}
		}
	}

	// Every simple value and list capacity one object carries. Each object is
	// walked on its own: parts of the tree are shared, and counting a shared
	// value against whichever object reached it first would move it between
	// objects when the list changes.
	private static void checkTypesAndCapacities (
		final ComplexProperty packet, final List<Breach> breaches) {

		final String objectID = text(packet, "ObjectID");
		final String objectName = text(packet, "ObjectName");
		final String id = key(objectID);

		PropertyTree.walkWithPath(packet, (path, property) -> {
			if (property instanceof SimpleProperty) {
				final SimpleProperty simple = (SimpleProperty) property;
				if (simple.obj != null && simple.type != null && !fits(simple.type, simple.obj)) {
					final String label = !path.isEmpty() ? path
						: (simple.name == null ? "a value" : simple.name);
					final String expectedLabel = simple.type.schemaKey != null
						? simple.type.schemaKey
						: (simple.type.type != null ? simple.type.type.getSimpleName() : "unknown");
					breaches.add(new Breach(Kind.TYPE_MISMATCH, objectName, objectID
						, "TYPE|" + id + "|" + label
						, String.format("%s is held as %s where %s belongs, and the file stops "
							+ "reading there", label, simple.obj.getClass().getSimpleName()
							, expectedLabel)));
				}

				return;
			}

			if (property instanceof CollectionProperty) {
				final CollectionProperty list = (CollectionProperty) property;
				for (final Property field : list.properties) {
					if (field instanceof SimpleProperty
						&& "Capacity".equals(field.name)
						&& field.obj instanceof Number
						&& ((Number) field.obj).intValue() < list.items.size()) {

						final String label = !path.isEmpty() ? path
							: (list.name == null ? "a list" : list.name);
						breaches.add(new Breach(Kind.LIST_CAPACITY, objectName, objectID
							, "CAPACITY|" + id + "|" + label
							, String.format("%s has Capacity %d for %d item%s"
								, label
								, ((Number) field.obj).intValue()
								, list.items.size()
								, list.items.size() == 1 ? "" : "s")));
					}
				}
			}
		});
	}

	private static final Map<Class<?>, Class<?>> BOXED = new HashMap<Class<?>, Class<?>>() {{
		put(boolean.class, Boolean.class);
		put(byte.class, Byte.class);
		put(char.class, Character.class);
		put(short.class, Short.class);
		put(int.class, Integer.class);
		put(long.class, Long.class);
		put(float.class, Float.class);
		put(double.class, Double.class);
	}};

	/** Whether the serializer would write {@code value} as a {@code declared}. */
	static boolean fits (final TypePair declared, final Object value) {
		if (declared == null) {
			return true;
		}

		if (declared.schemaKey != null && WireSchema.isDeclarativeEnum(declared.schemaKey)) {
			if (value instanceof Integer) {
				return true;
			}

			return value instanceof WireEnumValue
				&& declared.schemaKey.equals(((WireEnumValue) value).schemaKey());
		}

		final Class<?> cls = declared.type;
		if (cls == null) {
			return true;
		}

		final Class<?> boxed = BOXED.containsKey(cls) ? BOXED.get(cls) : cls;
		if (BOXED.containsValue(boxed) || boxed == String.class || boxed == UUID.class
			|| boxed == UnsignedInteger.class) {

			return boxed.isInstance(value);
		}

		if (cls.isEnum()) {
			return cls.isInstance(value) || value instanceof Integer;
		}

		// Anything else is written by its own shape; nothing here to judge.
		return true;
	}

	private static int size (final Property list) {
		if (list instanceof CollectionProperty) {
			return ((CollectionProperty) list).items.size();
		}

		if (list instanceof SingleDimensionalArrayProperty) {
			return ((SingleDimensionalArrayProperty) list).items.size();
		}

		return -1;
	}

	/** The GUIDs a list names, leaving out empty slots. */
	private static List<String> guids (final Property list) {
		final List<Object> items = new ArrayList<>();
		if (list instanceof CollectionProperty) {
			items.addAll(((CollectionProperty) list).items);
		} else if (list instanceof SingleDimensionalArrayProperty) {
			items.addAll(((SingleDimensionalArrayProperty) list).items);
		}

		final List<String> guids = new ArrayList<>();
		for (final Object item : items) {
			if (!(item instanceof SimpleProperty) || ((SimpleProperty) item).obj == null) {
				continue;
			}

			final Object value = ((SimpleProperty) item).obj;
			if (value instanceof UUID
				&& ((UUID) value).getMostSignificantBits() == 0
				&& ((UUID) value).getLeastSignificantBits() == 0) {

				continue;
			}

			final String text = String.valueOf(value);
			if (!text.isEmpty() && !"00000000-0000-0000-0000-000000000000".equals(text)) {
				guids.add(text);
			}
		}

		return guids;
	}

	private static String text (final ComplexProperty complex, final String name) {
		for (final Property property : complex.properties) {
			if (property instanceof SimpleProperty && name.equals(property.name)) {
				final Object value = ((SimpleProperty) property).obj;
				return value == null ? "" : String.valueOf(value);
			}
		}

		return "";
	}

	private static String key (final String guid) {
		return guid == null ? "" : guid.toLowerCase();
	}
}
