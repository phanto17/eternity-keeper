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

package uk.me.mantas.eternity.tests.save;

import org.junit.Test;
import uk.me.mantas.eternity.save.EquipmentSlots;
import uk.me.mantas.eternity.save.model.GuidList;
import uk.me.mantas.eternity.tests.TestHarness;

import static org.junit.Assert.*;

public class EquipmentSlotsTest extends TestHarness {
	@Test
	public void slotOrderMatchesSerializedEquipment () {
		assertEquals(11, EquipmentSlots.COUNT);
		// Hands precedes the rings in EquipmentSet.SerializedEquipment.
		assertEquals("Hands", EquipmentSlots.key(3));
		assertEquals("RightRing", EquipmentSlots.key(4));
		assertEquals("LeftRing", EquipmentSlots.key(5));
		assertEquals("Cape", EquipmentSlots.key(EquipmentSlots.CAPE));
		assertEquals("", EquipmentSlots.flag(EquipmentSlots.CAPE));
		assertEquals("GrimoireSlot", EquipmentSlots.flag(EquipmentSlots.GRIMOIRE));
		assertEquals("PetSlot", EquipmentSlots.flag(EquipmentSlots.PET));
		assertEquals("right-hand ring", EquipmentSlots.label(4));
	}

	@Test
	public void weaponSetAndEmptyGuidHelpers () {
		assertEquals("I", EquipmentSlots.weaponSetRoman(0));
		assertEquals("IV", EquipmentSlots.weaponSetRoman(3));
		assertEquals("7", EquipmentSlots.weaponSetRoman(6));
		assertEquals("weapon set II, off hand", EquipmentSlots.weaponHandPlace(3));
		assertEquals(GuidList.EMPTY, EquipmentSlots.EMPTY_GUID);
		assertTrue(EquipmentSlots.isEmptyGuid(null));
		assertTrue(EquipmentSlots.isEmptyGuid(""));
		assertTrue(EquipmentSlots.isEmptyGuid(EquipmentSlots.EMPTY_GUID));
		assertFalse(EquipmentSlots.isEmptyGuid("09517a0d-4fec-407c-a749-a531f3be64e0"));
	}
}
