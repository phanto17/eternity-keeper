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

package uk.me.mantas.eternity.tests.serializer;

import org.junit.Test;
import uk.me.mantas.eternity.game.CharacterStats;
import uk.me.mantas.eternity.game.DatabaseString;
import uk.me.mantas.eternity.save.model.TypedValue;
import uk.me.mantas.eternity.serializer.PacketInvariants;
import uk.me.mantas.eternity.serializer.SharpSerializer;
import uk.me.mantas.eternity.serializer.TypePair;
import uk.me.mantas.eternity.serializer.WireEnumValue;
import uk.me.mantas.eternity.serializer.WireSchema;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.*;

/**
 * Verifies the declarative {@code wire-schema.json} contract: struct fields
 * (including inherited fields), aliases, domain vs declarative enums, explicit
 * integer codes, {@link TypedValue} coercion, and {@link PacketInvariants}.
 */
public class WireSchemaTest extends TestHarness {
	@Test
	public void loadsStructsEnumsAndAliasesFromResource () {
		assertTrue(WireSchema.structCount() >= 90);
		assertEquals(64, WireSchema.enumCount());

		// Direct and inherited struct fields
		assertEquals(Optional.of("System.String"),
			WireSchema.fieldSchemaKey(WireSchema.OBJECT_PACKET, "ObjectID"));
		assertEquals(Optional.of("UnityEngine.Vector3"),
			WireSchema.fieldSchemaKey(WireSchema.OBJECT_PACKET, "Location"));
		assertEquals(Optional.of("System.Int32"),
			WireSchema.fieldSchemaKey("System.Collections.Generic.List", "Capacity"));
		assertEquals(Optional.of("System.Boolean"),
			WireSchema.fieldSchemaKey("PrerequisiteData", "IsNot"));
		assertEquals(Optional.of("System.String"),
			WireSchema.fieldSchemaKey("StrongholdGuestHireling", "HiredGlobalVariableName"));
		assertEquals(Optional.of("System.Boolean"),
			WireSchema.fieldSchemaKey("StrongholdGuestHireling", "LeavesAfterFullPayCycle"));
		assertEquals(Optional.of("DatabaseString+StringTableType"),
			WireSchema.fieldSchemaKey("CharacterDatabaseString", "StringTableSerialized"));

		// Alias resolution
		assertEquals("System.String[]", WireSchema.normalizeKey("Phrase[], Assembly-CSharp"));
		assertEquals(String[].class, WireSchema.resolveJavaClass("Phrase[]"));
	}

	@Test
	public void decodesAndEncodesDomainAndDeclarativeEnumsFaithfully () {
		// Domain Java enums decode to their real Enum constants
		assertEquals(CharacterStats.Class.Wizard, WireSchema.decodeEnum("CharacterStats+Class", 4));
		assertEquals(DatabaseString.StringTableType.Cyclopedia,
			WireSchema.decodeEnum("DatabaseString+StringTableType", 900));
		assertEquals(900, WireSchema.enumCode(DatabaseString.StringTableType.Cyclopedia));
		assertEquals(4, WireSchema.enumCode(CharacterStats.Class.Wizard));

		// Declarative enums decode to immutable WireEnumValue singletons
		final Object push = WireSchema.decodeEnum("StatusEffect+ModifiedStat", 10000);
		assertTrue(push instanceof WireEnumValue);
		assertEquals("Push", ((WireEnumValue) push).name());
		assertEquals(10000, ((WireEnumValue) push).code());
		assertEquals("uk.me.mantas.eternity.game.StatusEffect$ModifiedStat",
			((WireEnumValue) push).typeKey());

		// Unmapped explicit bitmask must NOT alias a sequential ordinal
		assertEquals(Integer.valueOf(6), WireSchema.decodeEnum("DifficultyScaling+Scaler", 6));

		// UI structure export contains both domain and declarative enums
		final Map<String, List<String>> structures = WireSchema.allEnumNamesByTypeKey();
		assertTrue(structures.containsKey("uk.me.mantas.eternity.game.CharacterStats$Class"));
		assertTrue(structures.containsKey("uk.me.mantas.eternity.game.Gender"));
		assertTrue(structures.containsKey("uk.me.mantas.eternity.game.TacticalMode"));
		assertTrue(structures.containsKey("uk.me.mantas.eternity.game.KeyCode"));
	}

	@Test
	public void wireEnumRoundTripsThroughSerializerAndTypedValue () throws Exception {
		final WireEnumValue male = WireSchema.wireEnum("Gender", "Male").get();
		final WireEnumValue female = WireSchema.wireEnum("Gender", "Female").get();
		assertEquals(female, TypedValue.from(male, "Female"));

		try {
			TypedValue.from(male, "NotAGender");
			fail("expected WriteRefusedException for unknown enum constant");
		} catch (final WriteRefusedException expected) {
			assertTrue(expected.getMessage().contains("NotAGender"));
		}

		final File file = Files.createTempFile(PREFIX, null).toFile();
		final SimpleProperty count = new SimpleProperty("Root", new TypePair(int.class, "System.Int32"));
		count.value = 1;
		count.obj = 1;

		final SimpleProperty prop = new SimpleProperty("Root", TypePair.of("Gender", "Gender, Assembly-CSharp"));
		prop.value = female;
		prop.obj = female;

		final SharpSerializer writer = new SharpSerializer(file.getAbsolutePath());
		writer.serialize(count);
		writer.serialize(prop);

		final SharpSerializer reader = new SharpSerializer(file.getAbsolutePath());
		assertTrue(reader.deserialize().isPresent());
		final Optional<Property> read = reader.deserialize();
		assertTrue(read.isPresent());
		assertEquals(female, ((SimpleProperty) read.get()).value);
	}

	@Test
	public void packetInvariantsValidatesDeclarativeEnumTypes () {
		final WireEnumValue female = WireSchema.wireEnum("Gender", "Female").get();
		final WireEnumValue otherEnum = WireSchema.wireEnum("TacticalMode", "RoundBased").get();

		final ComplexProperty root = new ComplexProperty("Root", TypePair.of(WireSchema.OBJECT_PACKET, null));
		final SimpleProperty badField = new SimpleProperty("Sex", TypePair.of("Gender", null));
		badField.value = otherEnum;
		badField.obj = otherEnum;
		root.properties.add(badField);

		final SimpleProperty count = new SimpleProperty("Count", new TypePair(int.class, null));
		count.value = 1;
		count.obj = 1;

		assertEquals(1, PacketInvariants.check(Collections.singletonList(root), count).size());

		badField.value = female;
		badField.obj = female;
		assertTrue(PacketInvariants.check(Collections.singletonList(root), count).isEmpty());

		// Unknown raw Integer code is still permitted on round-trip
		badField.value = 99;
		badField.obj = 99;
		assertTrue(PacketInvariants.check(Collections.singletonList(root), count).isEmpty());
	}
}
