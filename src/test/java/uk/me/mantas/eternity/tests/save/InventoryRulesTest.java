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

package uk.me.mantas.eternity.tests.save;

import org.apache.commons.io.FileUtils;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.save.EquipmentSlots;
import uk.me.mantas.eternity.save.InventoryRules;
import uk.me.mantas.eternity.save.ItemCatalog;
import uk.me.mantas.eternity.save.model.ComponentBuilder;
import uk.me.mantas.eternity.save.model.GuidList;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.*;

/**
 * Direct unit tests for the shared game legality rules in {@link InventoryRules}.
 */
public class InventoryRulesTest extends TestHarness {

	@Test
	public void wornSlotRefusalEnforcesRaceClassPlayerAndDeprecatedCape () {
		assertEquals("no head slot (godlike)"
			, InventoryRules.wornSlotRefusal(true, "Godlike", "Fighter", EquipmentSlots.HEAD, EquipmentSlots.COUNT));
		assertNull(
			InventoryRules.wornSlotRefusal(true, "Human", "Fighter", EquipmentSlots.HEAD, EquipmentSlots.COUNT));

		assertEquals("only wizards have a grimoire slot"
			, InventoryRules.wornSlotRefusal(true, "Human", "Fighter", EquipmentSlots.GRIMOIRE, EquipmentSlots.COUNT));
		assertNull(
			InventoryRules.wornSlotRefusal(true, "Human", "Wizard", EquipmentSlots.GRIMOIRE, EquipmentSlots.COUNT));

		assertEquals("only the main character has a pet slot"
			, InventoryRules.wornSlotRefusal(false, "Human", "Fighter", EquipmentSlots.PET, EquipmentSlots.COUNT));
		assertNull(
			InventoryRules.wornSlotRefusal(true, "Human", "Fighter", EquipmentSlots.PET, EquipmentSlots.COUNT));

		assertEquals("the game no longer uses the cape slot"
			, InventoryRules.wornSlotRefusal(true, "Human", "Fighter", EquipmentSlots.CAPE, EquipmentSlots.COUNT));
		assertEquals("no such slot"
			, InventoryRules.wornSlotRefusal(true, "Human", "Fighter", EquipmentSlots.COUNT, EquipmentSlots.COUNT));
	}

	@Test
	public void classRefusalFormatsSingleAndMultipleRestrictedClasses () throws Exception {
		final File catalogDir = EKUtils.createTempDir(PREFIX).get();
		FileUtils.write(new File(catalogDir, "catalog.json")
			, "{"
			+ "\"wizard_hat\":{\"name\":\"Wizard Hat\",\"classes\":[\"Wizard\"]},"
			+ "\"holy_plate\":{\"name\":\"Holy Plate\",\"classes\":[\"Fighter\",\"Paladin\"]},"
			+ "\"caster_robe\":{\"name\":\"Caster Robe\",\"classes\":[\"Cipher\",\"Priest\",\"Wizard\"]},"
			+ "\"plain_ring\":{\"name\":\"Plain Ring\",\"classes\":[]}"
			+ "}", "UTF-8");

		ItemCatalog.useCatalogAt(catalogDir);
		try {
			assertNull(InventoryRules.classRefusal("wizard_hat", "Wizard"));
			assertEquals("for wizards only", InventoryRules.classRefusal("wizard_hat", "Fighter"));
			assertEquals("for fighters and paladins only", InventoryRules.classRefusal("holy_plate", "Wizard"));
			assertEquals("for ciphers, priests and wizards only", InventoryRules.classRefusal("caster_robe", "Rogue"));
			assertNull(InventoryRules.classRefusal("plain_ring", "Monk"));
		} finally {
			ItemCatalog.useNoCatalog();
		}
	}

	@Test
	public void slotLimitsSoulbindingAndCharacterNaming () {
		final UUID ownerId = UUID.randomUUID();
		final SaveObject character = SaveObject.builder("Player_Fallback(Clone)_0", ownerId, "")
			.component(ComponentBuilder.of("CharacterStats")
				.integer("BonusWeaponSets", 2)
				.integer("BonusQuickSlots", 1)
				.text("OverrideName", "Watcher")
				.build())
			.build();

		assertEquals(4, InventoryRules.maxWeaponSets(character));
		assertEquals(5, InventoryRules.maxQuickSlots(character));
		assertEquals("Watcher", InventoryRules.characterName(character));

		final SaveObject unbound = SaveObject.builder("Ring(Clone)", UUID.randomUUID(), "")
			.component(ComponentBuilder.of("EquipmentSoulbind")
				.guid("BoundGuid", UUID.fromString(GuidList.EMPTY))
				.build())
			.build();
		assertEquals(Optional.empty(), InventoryRules.boundTo(unbound));

		final SaveObject bound = SaveObject.builder("Sceptre(Clone)", UUID.randomUUID(), "")
			.component(ComponentBuilder.of("EquipmentSoulbind")
				.guid("BoundGuid", ownerId)
				.build())
			.build();
		assertEquals(Optional.of(ownerId.toString()), InventoryRules.boundTo(bound));
	}
}
