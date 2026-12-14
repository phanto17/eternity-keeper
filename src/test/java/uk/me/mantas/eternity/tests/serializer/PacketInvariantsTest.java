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

package uk.me.mantas.eternity.tests.serializer;

import org.apache.commons.io.FileUtils;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.game.ComponentPersistencePacket;
import uk.me.mantas.eternity.game.ObjectPersistencePacket;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.PacketInvariants;
import uk.me.mantas.eternity.serializer.PacketInvariants.Breach;
import uk.me.mantas.eternity.serializer.PacketInvariants.Kind;
import uk.me.mantas.eternity.serializer.TypePair;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.serializer.properties.SingleDimensionalArrayProperty;
import uk.me.mantas.eternity.tests.TestHarness;
import uk.me.mantas.eternity.tests.save.ShortReadTest;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.*;

/**
 * The save invariants checked directly on the property tree that the serializer
 * writes — serving both the opener's validation banner and the pre-write gate.
 */
public class PacketInvariantsTest extends TestHarness {
	private static final String GUID_A = "aaaaaaaa-0000-0000-0000-000000000001";
	private static final String GUID_B = "bbbbbbbb-0000-0000-0000-000000000002";
	private static final String MISSING = "cccccccc-0000-0000-0000-000000000003";

	private static SimpleProperty simple (final String name, final Class<?> type, final Object value) {
		final SimpleProperty property = new SimpleProperty(name, new TypePair(type, null));
		property.value = value;
		property.obj = value;
		return property;
	}

	/** A packet with a matching InstanceID, which is the healthy shape. */
	private static ComplexProperty packet (final String name, final String objectID) {
		final ComplexProperty packet =
			new ComplexProperty(null, new TypePair(ObjectPersistencePacket.class, null));

		packet.properties.add(simple("ObjectName", String.class, name));
		packet.properties.add(simple("ObjectID", String.class, objectID));
		packet.properties.add(simple("Parent", String.class, "none"));

		final SingleDimensionalArrayProperty components =
			new SingleDimensionalArrayProperty("ComponentPackets"
				, new TypePair(ComponentPersistencePacket[].class, null));

		packet.properties.add(components);
		final DictionaryProperty instanceVars = component(packet, "InstanceID");
		put(instanceVars, "Guid", UUID.class, UUID.fromString(objectID));
		return packet;
	}

	private static DictionaryProperty component (final ComplexProperty packet, final String type) {
		final SingleDimensionalArrayProperty components =
			packet.<SingleDimensionalArrayProperty>findProperty("ComponentPackets").get();

		final ComplexProperty component =
			new ComplexProperty(null, new TypePair(ComponentPersistencePacket.class, null));
		component.properties.add(simple("TypeString", String.class, type));

		final DictionaryProperty variables =
			new DictionaryProperty("Variables", new TypePair(java.util.HashMap.class, null));
		component.properties.add(variables);

		components.items.add(component);
		return variables;
	}

	private static void put (
		final DictionaryProperty variables
		, final String key
		, final Class<?> type
		, final Object value) {

		put(variables, key, simple("Value", type, value));
	}

	private static void put (
		final DictionaryProperty variables, final String key, final Property value) {

		variables.items.add(new SimpleEntry<>(simple("Key", String.class, key), value));
	}

	private static CollectionProperty collection (final int capacity, final Property... items) {
		final CollectionProperty list =
			new CollectionProperty("Value", new TypePair(List.class, null));

		list.properties.add(simple("Capacity", int.class, capacity));
		list.items.addAll(Arrays.asList(items));
		return list;
	}

	private static CollectionProperty guids (final UUID... ids) {
		final Property[] items = new Property[ids.length];
		for (int i = 0; i < ids.length; i++) {
			items[i] = simple(null, UUID.class, ids[i]);
		}

		return collection(Math.max(4, ids.length), items);
	}

	private static CollectionProperty strings (final String... values) {
		final Property[] items = new Property[values.length];
		for (int i = 0; i < values.length; i++) {
			items[i] = simple(null, String.class, values[i]);
		}

		return collection(Math.max(4, values.length), items);
	}

	private static List<Breach> check (final Property... packets) {
		return PacketInvariants.check(Arrays.asList(packets), simple("Count", int.class, packets.length));
	}

	@Test
	public void aHealthySaveReportsNothing () {
		assertTrue(check(packet("Player_Elwyn", GUID_A),
			packet("Sword(Clone)", GUID_B)).isEmpty());
	}

	@Test
	public void twoObjectsCannotShareAnID () {
		final List<Breach> breaches =
			check(packet("Sword(Clone)", GUID_A), packet("Sword(Clone)", GUID_A));

		assertEquals(1, breaches.size());
		assertEquals(Kind.DUPLICATE_OBJECT_ID, breaches.get(0).kind);
		assertTrue(breaches.get(0).detail.contains("2"));
	}

	@Test
	public void anObjectsInstanceIDMustBeItsOwnID () {
		final ComplexProperty odd = packet("Ring(Clone)", GUID_A);
		final SingleDimensionalArrayProperty components =
			odd.<SingleDimensionalArrayProperty>findProperty("ComponentPackets").get();
		final ComplexProperty instanceID = (ComplexProperty) components.items.get(0);
		final DictionaryProperty vars = instanceID.<DictionaryProperty>findProperty("Variables").get();
		Property.update(vars.findEntry("Guid").get(), UUID.fromString(GUID_B));

		final List<Breach> breaches = check(odd);
		assertEquals(1, breaches.size());
		assertEquals(Kind.INSTANCE_ID_MISMATCH, breaches.get(0).kind);
		assertEquals("Ring(Clone)", breaches.get(0).objectName);
	}

	@Test
	public void anObjectWithNoInstanceIDIsFine () {
		final ComplexProperty property = packet("Global(Clone)", GUID_A);
		property.<SingleDimensionalArrayProperty>findProperty("ComponentPackets").get().items.clear();

		assertTrue(check(property).isEmpty());
	}

	@Test
	public void theTwoInventoryListsMustBeTheSameLength () {
		final ComplexProperty owner = packet("Player_Elwyn", GUID_A);
		final DictionaryProperty inventory = component(owner, "PlayerInventory");
		put(inventory, "ItemList", strings("a", "b"));
		put(inventory, "SerializedItemList", guids(UUID.fromString(GUID_B)));

		final List<Breach> breaches = check(owner, packet("Sword", GUID_B));
		assertEquals(1, breaches.size());
		assertEquals(Kind.ITEM_LIST_LENGTH, breaches.get(0).kind);
	}

	@Test
	public void everyCarriedItemMustHaveItsOwnPacket () {
		final ComplexProperty owner = packet("Player_Elwyn", GUID_A);
		final DictionaryProperty inventory = component(owner, "PlayerInventory");
		put(inventory, "ItemList", strings("a"));
		put(inventory, "SerializedItemList", guids(UUID.fromString(MISSING)));

		final List<Breach> breaches = check(owner);
		assertEquals(1, breaches.size());
		assertEquals(Kind.UNRESOLVED_ITEM, breaches.get(0).kind);
		assertTrue(breaches.get(0).detail.toLowerCase().contains(MISSING));
	}

	@Test
	public void everyWornAndHeldItemMustHaveItsOwnPacketToo () {
		final ComplexProperty owner = packet("Player_Elwyn", GUID_A);
		final DictionaryProperty equipment = component(owner, "Equipment");
		put(equipment, "EquipmentSetSerialized", guids(UUID.fromString(MISSING)));
		put(equipment, "WeaponSetsSerialized", guids(UUID.fromString(MISSING)));

		final List<Breach> breaches = check(owner);
		assertEquals(2, breaches.size());
		assertEquals(Kind.UNRESOLVED_EQUIPMENT, breaches.get(0).kind);
		assertEquals(Kind.UNRESOLVED_EQUIPMENT, breaches.get(1).kind);
	}

	@Test
	public void anEmptyEquipmentSlotIsNotAProblem () {
		final ComplexProperty owner = packet("Player_Elwyn", GUID_A);
		final DictionaryProperty equipment = component(owner, "Equipment");
		put(equipment, "EquipmentSetSerialized", guids(new UUID(0, 0), null, new UUID(0, 0)));

		assertTrue(check(owner).isEmpty());
	}

	@Test
	public void theLeadingCountMustMatchTheContents () {
		final List<Breach> breaches = PacketInvariants.check(
			Arrays.asList(packet("Player_Elwyn", GUID_A), packet("Sword", GUID_B))
			, simple("Count", int.class, 1));

		assertEquals(1, breaches.size());
		assertEquals(Kind.OBJECT_COUNT, breaches.get(0).kind);
		assertTrue(breaches.get(0).detail.contains("1"));
		assertTrue(breaches.get(0).detail.contains("2"));
	}

	@Test
	public void typeMismatchAndCapacityBelowCountAreReported () {
		final ComplexProperty owner = packet("Player_Elwyn", GUID_A);
		final DictionaryProperty stats = component(owner, "CharacterStats");
		put(stats, "Experience", int.class, 999L);
		put(stats, "Abilities", collection(1, simple(null, String.class, "a"), simple(null, String.class, "b")));

		final List<Breach> breaches = check(owner);
		assertEquals(2, breaches.size());
		assertTrue(breaches.stream().anyMatch(b -> b.kind == Kind.TYPE_MISMATCH));
		assertTrue(breaches.stream().anyMatch(b -> b.kind == Kind.LIST_CAPACITY));
	}

	@Test
	public void severalProblemsAreAllReported () {
		final ComplexProperty odd = packet("Ring(Clone)", GUID_A);
		final SingleDimensionalArrayProperty components =
			odd.<SingleDimensionalArrayProperty>findProperty("ComponentPackets").get();
		final DictionaryProperty vars =
			((ComplexProperty) components.items.get(0)).<DictionaryProperty>findProperty("Variables").get();
		Property.update(vars.findEntry("Guid").get(), UUID.fromString(GUID_B));

		final List<Breach> breaches = PacketInvariants.check(
			Arrays.asList(odd, packet("Ring(Clone)", GUID_A))
			, simple("Count", int.class, 5));

		assertEquals(3, breaches.size());
		assertTrue(breaches.stream().anyMatch(b -> b.kind == Kind.DUPLICATE_OBJECT_ID));
		assertTrue(breaches.stream().anyMatch(b -> b.kind == Kind.INSTANCE_ID_MISMATCH));
		assertTrue(breaches.stream().anyMatch(b -> b.kind == Kind.OBJECT_COUNT));
	}

	@Test
	public void nothingIsSaidAboutNothing () {
		assertTrue(PacketInvariants.check((List<Property>) null, simple("Count", int.class, 0)).isEmpty());
		assertTrue(PacketInvariants.check(new ArrayList<>(), simple("Count", int.class, 0)).isEmpty());
		assertTrue(PacketInvariants.check((DeserializedPackets) null).isEmpty());
	}

	@Test
	public void aFileReadShortSaysSo () throws Exception {
		final File resources = new File(getClass().getResource("/").toURI());
		final File world = new File(EKUtils.createTempDir(PREFIX).get(), "MobileObjects.save");
		FileUtils.copyFile(new File(resources, "MobileObjects.save"), world);
		ShortReadTest.cutShort(world, "Global(Clone)");

		final DeserializedPackets partial =
			new PacketDeserializer(world).deserializeEvenIfShort().get();

		final Optional<Breach> breach = PacketInvariants.shortRead(partial);
		assertTrue(breach.isPresent());
		assertEquals(Kind.SHORT_READ, breach.get().kind);
		assertTrue(breach.get().detail
			, breach.get().detail.startsWith("only 22 of the 23 objects in MobileObjects.save"));

		final List<Breach> breaches = PacketInvariants.check(partial);
		assertEquals(breaches.toString(), 1, breaches.size());
		assertEquals(Kind.SHORT_READ, breaches.get(0).kind);
		assertTrue("short read must not duplicate as OBJECT_COUNT in initialBreaches"
			, partial.initialBreaches().isEmpty());

		assertFalse(PacketInvariants.shortRead(new PacketDeserializer(
			new File(resources, "MobileObjects.save")).deserialize().get()).isPresent());
	}

	@Test
	public void theRealFixturesPassCleanly ()
		throws URISyntaxException, IOException {

		final File resources = new File(getClass().getResource("/").toURI());
		for (final String fixture
			: new String[]{"MobileObjects.save", "GrimoireManagerTest/MobileObjects.save"}) {

			final Optional<DeserializedPackets> packets =
				new PacketDeserializer(new File(resources, fixture)).deserialize();

			assertTrue(fixture, packets.isPresent());
			final List<Breach> breaches = PacketInvariants.check(packets.get());
			assertEquals(fixture + ": " + breaches, 0, breaches.size());
			assertTrue(fixture, packets.get().initialBreaches().isEmpty());
		}
	}
}
