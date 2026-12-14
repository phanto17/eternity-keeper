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

import uk.me.mantas.eternity.save.model.GuidList;

/**
 * Single source of truth for the game's {@code EquipmentSet.SerializedEquipment}
 * layout, item-equippable slot flags, weapon set labels, and empty-slot GUID.
 *
 * <p>The serialized array order differs from the {@code Equippable.EquipmentSlot}
 * enum (Hands precedes the two ring slots in the serialized array), and index 6
 * is the deprecated cape slot, which is always empty in real saves.
 */
public final class EquipmentSlots {
	/** The all-zero UUID an unused equipment or weapon slot holds. */
	public static final String EMPTY_GUID = GuidList.EMPTY;

	public static final int COUNT = 11;
	public static final int HEAD = 0;
	public static final int CAPE = 6;
	public static final int GRIMOIRE = 9;
	public static final int PET = 10;

	/** Weapon sets every character starts with before {@code BonusWeaponSets}. */
	public static final int BASE_WEAPON_SETS = 2;

	private static final String[] KEYS = {
		"Head", "Neck", "Chest", "Hands", "RightRing", "LeftRing"
		, "Cape", "Feet", "Waist", "Grimoire", "Pet"
	};

	private static final String[] LABELS = {
		"head", "neck", "chest", "hands", "right-hand ring", "left-hand ring"
		, "cape", "feet", "waist", "grimoire", "pet"
	};

	private static final String[] FLAGS = {
		"HeadSlot", "NeckSlot", "ArmorSlot", "HandSlot", "RingRightHandSlot"
		, "RingLeftHandSlot", "", "FeetSlot", "WaistSlot", "GrimoireSlot", "PetSlot"
	};

	private static final String[] WEAPON_SETS = {"I", "II", "III", "IV", "V", "VI"};

	private EquipmentSlots () {}

	/** Wire/UI slot key ("Head", "RightRing", ...). */
	public static String key (final int index) {
		return index >= 0 && index < KEYS.length ? KEYS[index] : "Slot" + index;
	}

	/** Human-readable slot name ("head", "right-hand ring", ...). */
	public static String label (final int index) {
		return index >= 0 && index < LABELS.length ? LABELS[index] : "slot " + (index + 1);
	}

	/** Required {@code Equippable} slot flag, or empty string for deprecated/unknown slots. */
	public static String flag (final int index) {
		return index >= 0 && index < FLAGS.length ? FLAGS[index] : "";
	}

	/** Roman numeral for weapon set index 0..5, falling back to 1-based digits. */
	public static String weaponSetRoman (final int setIndex) {
		return setIndex >= 0 && setIndex < WEAPON_SETS.length
			? WEAPON_SETS[setIndex] : String.valueOf(setIndex + 1);
	}

	/** Human-readable weapon hand location ("weapon set II, off hand"). */
	public static String weaponHandPlace (final int handIndex) {
		return "weapon set " + weaponSetRoman(handIndex / 2)
			+ (handIndex % 2 == 0 ? ", main hand" : ", off hand");
	}

	/** Whether {@code guid} represents an unoccupied slot. */
	public static boolean isEmptyGuid (final String guid) {
		return guid == null || guid.isEmpty() || EMPTY_GUID.equals(guid);
	}
}
