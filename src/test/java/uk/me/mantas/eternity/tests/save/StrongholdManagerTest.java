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

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.game.StrongholdUpgrade;
import uk.me.mantas.eternity.save.StrongholdCatalog;
import uk.me.mantas.eternity.save.StrongholdManager;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.save.model.ValueList;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.*;

// Building and demolishing stronghold upgrades in a save.
//
// The awkward part is that Prestige and Security are plain persisted scalars.
// Stronghold.CompleteBuildingUpgrade() adds the upgrade's adjustments once, at
// the moment of building, and DestroyUpgrade() takes them back off; nothing
// recalculates either number from m_upgradesBuilt on load. So appending to the
// list is only half the edit -- the other half is doing the arithmetic the game
// would have done, or the save ends up in a state it could never have reached.
public class StrongholdManagerTest extends TestHarness {
	private static final String CATALOG = "{"
		+ "\"maxHirelings\":8"
		+ ",\"upgrades\":{"
		+ "\"EasternBarbican\":{\"ordinal\":27,\"name\":\"Eastern Barbican\""
		+ ",\"cost\":0,\"days\":0,\"prestige\":1,\"security\":2,\"order\":1"
		+ ",\"global\":\"b_Eastern_Barbican\"}"
		+ ",\"MainKeep\":{\"ordinal\":4,\"name\":\"Main Keep\",\"cost\":1400"
		+ ",\"days\":3,\"prestige\":3,\"security\":4,\"order\":4"
		+ ",\"prerequisite\":\"EasternBarbican\"}"
		+ ",\"Bailey\":{\"ordinal\":3,\"name\":\"Bailey\",\"cost\":800,\"days\":2"
		+ ",\"prestige\":2,\"security\":0,\"order\":5,\"prerequisite\":\"MainKeep\"}"
		+ ",\"Dungeons\":{\"ordinal\":6,\"name\":\"Dungeons\",\"cost\":1200"
		+ ",\"days\":2,\"prestige\":0,\"security\":0,\"order\":11"
		+ ",\"prerequisite\":\"MainKeep\"}"
		+ "}}";

	private File setupSave () throws URISyntaxException, IOException {
		final Optional<File> workingDir = EKUtils.createTempDir(PREFIX);
		assertTrue(workingDir.isPresent());

		final File saveDir = new File(workingDir.get(), "target.savegame");
		assertTrue(saveDir.mkdir());

		final File resources = new File(getClass().getResource("/").toURI());
		FileUtils.copyFileToDirectory(new File(resources, "MobileObjects.save"), saveDir);

		final Optional<File> catalogDir = EKUtils.createTempDir(PREFIX);
		assertTrue(catalogDir.isPresent());
		FileUtils.write(
			new File(catalogDir.get(), "stronghold.json"), CATALOG, "UTF-8");
		StrongholdCatalog.useCatalogAt(catalogDir.get());

		return saveDir;
	}

	@After
	public void restoreCatalog () {
		StrongholdCatalog.useNoCatalog();
	}

	private Component stronghold (final File saveDir) throws IOException {
		final Optional<DeserializedPackets> packets =
			new PacketDeserializer(new File(saveDir, "MobileObjects.save")).deserialize();

		assertTrue(packets.isPresent());

		for (final SaveObject object : SaveModel.of(packets.get()).objects()) {
			final Optional<Component> component = object.component("Stronghold");
			if (component.isPresent()) {
				return component.get();
			}
		}

		fail("no Stronghold component in the fixture");
		return null;
	}

	private Map<String, Integer> globals (final File saveDir) throws IOException {
		final Optional<DeserializedPackets> packets =
			new PacketDeserializer(new File(saveDir, "MobileObjects.save")).deserialize();

		for (final SaveObject object : SaveModel.of(packets.get()).objects()) {
			final Optional<DictionaryProperty> dict = object.component("GlobalVariables")
				.flatMap(gv -> gv.dictionary("m_data"));
			if (dict.isPresent()) {
				final Map<String, Integer> map = new HashMap<>();
				for (final Map.Entry<Property, Property> entry : dict.get().items) {
					if (entry.getKey() instanceof SimpleProperty && entry.getValue() instanceof SimpleProperty) {
						final Object key = ((SimpleProperty) entry.getKey()).value;
						final Object value = ((SimpleProperty) entry.getValue()).value;
						if (key != null && value instanceof Number) {
							map.put(key.toString(), ((Number) value).intValue());
						}
					}
				}
				return map;
			}
		}

		fail("no GlobalVariables component in the fixture");
		return null;
	}

	private static List<String> built (final Component stronghold) {
		final Optional<ValueList> list = stronghold.valueList("m_upgradesBuilt");
		assertTrue(list.isPresent());
		return list.get().strings();
	}

	@Test
	public void aStrongholdNobodyOwnsYetCannotBeEdited ()
		throws URISyntaxException, IOException {

		// The fixture's SerializedIsActivated is false: the player has not
		// taken Caed Nua. Nothing may be written until they have.
		final File saveDir = setupSave();
		final StrongholdManager manager = new StrongholdManager(saveDir);

		assertFalse(manager.isActivated());
		try {
			manager.apply(Arrays.asList(StrongholdManager.Change.addUpgrade("MainKeep")));
			fail("a stronghold nobody owns was edited");
		} catch (final WriteRefusedException refused) {
			assertTrue(refused.getMessage(), refused.getMessage().contains("not the player's yet"));
		}

		assertEquals(0, built(stronghold(saveDir)).size());
	}

	@Test
	public void buildingAnUpgradeRecordsItAndPaysTheAdjustments ()
		throws URISyntaxException, IOException {

		final File saveDir = setupSave();
		final StrongholdManager manager = new StrongholdManager(saveDir);

		assertTrue(manager.apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("EasternBarbican")
			, StrongholdManager.Change.addUpgrade("MainKeep"))));

		final Component after = stronghold(saveDir);
		assertEquals(
			Arrays.asList("EasternBarbican", "MainKeep"), built(after));

		// 1 + 3 prestige, 2 + 4 security, exactly as the game would have added
		// them one upgrade at a time.
		assertEquals(Integer.valueOf(4), after.getInt("Prestige").get());
		assertEquals(Integer.valueOf(6), after.getInt("Security").get());
		assertEquals(Boolean.TRUE, after.getBoolean("SerializedIsActivated").get());
	}

	@Test
	public void demolishingAnUpgradeTakesTheAdjustmentsBackOff ()
		throws URISyntaxException, IOException {

		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("EasternBarbican")
			, StrongholdManager.Change.addUpgrade("MainKeep"))));

		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.removeUpgrade("MainKeep"))));

		final Component after = stronghold(saveDir);
		assertEquals(Arrays.asList("EasternBarbican"), built(after));
		assertEquals(Integer.valueOf(1), after.getInt("Prestige").get());
		assertEquals(Integer.valueOf(2), after.getInt("Security").get());
	}

	@Test
	public void buildingSomethingAlreadyBuiltChangesNothing ()
		throws URISyntaxException, IOException {

		// HasUpgrade() guards CompleteBuildingUpgrade in the game; without the
		// same guard the adjustments would be paid twice.
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("EasternBarbican"))));

		assertFalse(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.addUpgrade("EasternBarbican"))));

		final Component after = stronghold(saveDir);
		assertEquals(1, built(after).size());
		assertEquals(Integer.valueOf(1), after.getInt("Prestige").get());
	}

	@Test
	public void demolishingSomethingThatWasNeverBuiltChangesNothing ()
		throws URISyntaxException, IOException {

		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true))));

		assertFalse(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.removeUpgrade("Bailey"))));

		assertEquals(Integer.valueOf(0), stronghold(saveDir).getInt("Prestige").get());
	}

	@Test
	public void buildingKeepsTheUpgradesGlobalVariableInStep ()
		throws URISyntaxException, IOException {

		// UpgradeCompletedGlobalVariableName is "set to 1 when the upgrade is
		// built and back to 0 when it is destroyed"; area content keys off it,
		// so leaving it behind would show a built upgrade the world does not
		// reflect.
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("EasternBarbican"))));

		assertEquals(
			Integer.valueOf(1), globals(saveDir).get("b_Eastern_Barbican"));

		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.removeUpgrade("EasternBarbican"))));

		assertEquals(
			Integer.valueOf(0), globals(saveDir).get("b_Eastern_Barbican"));
	}

	@Test
	public void anUpgradeTheGameNeverConfiguredIsRefused ()
		throws URISyntaxException, IOException {

		// BeastVault is in the enum but has no data behind it, so the game
		// could never have built one.
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true))));

		try {
			new StrongholdManager(saveDir).apply(Arrays.asList(
				StrongholdManager.Change.addUpgrade("BeastVault")));
			fail("an upgrade the game never configured was built");
		} catch (final WriteRefusedException refused) {
			assertTrue(refused.getMessage(), refused.getMessage().contains("BeastVault"));
		}

		assertEquals(0, built(stronghold(saveDir)).size());
	}

	// One refused change in a batch was logged and skipped, the rest were
	// written, and the page was told the whole Apply had gone in (found by
	// review, 2026-10-27). A batch goes in whole or not at all.
	@Test
	public void aBatchWithARefusedChangeWritesNothingAndSaysWhich ()
		throws URISyntaxException, IOException {

		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true))));
		final byte[] before =
			FileUtils.readFileToByteArray(new File(saveDir, "MobileObjects.save"));

		try {
			new StrongholdManager(saveDir).apply(Arrays.asList(
				StrongholdManager.Change.addUpgrade("EasternBarbican")
				, StrongholdManager.Change.addUpgrade("BeastVault")));
			fail("a batch with a refused change was applied");
		} catch (final WriteRefusedException refused) {
			assertTrue(refused.getMessage(), refused.getMessage().contains("BeastVault"));
			assertTrue(refused.getMessage(), refused.getMessage().contains("Nothing was changed"));
		}

		assertArrayEquals(before
			, FileUtils.readFileToByteArray(new File(saveDir, "MobileObjects.save")));
	}

	@Test
	public void theUpgradeListStaysDeserializableAsItsOwnEnum ()
		throws URISyntaxException, IOException {

		// The list is a List<StrongholdUpgrade.Type> and the save stores each
		// entry by ordinal, so what goes in has to be the enum constant rather
		// than its name.
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("Dungeons"))));

		final List<Object> values = stronghold(saveDir).valueList("m_upgradesBuilt").get().values();
		final Object first = values.get(0);

		assertTrue(first instanceof StrongholdUpgrade.Type);
		assertEquals(StrongholdUpgrade.Type.Dungeons, first);
	}

	@Test
	public void theScalarsThePlayerCaresAboutAreWritable ()
		throws URISyntaxException, IOException {

		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.setNumber("Prestige", 40)
			, StrongholdManager.Change.setNumber("Security", 35)
			, StrongholdManager.Change.setNumber("AvailableTurns", 9)
			, StrongholdManager.Change.setNumber("m_Debt", 0))));

		final Component after = stronghold(saveDir);
		assertEquals(Integer.valueOf(40), after.getInt("Prestige").get());
		assertEquals(Integer.valueOf(35), after.getInt("Security").get());
		assertEquals(Integer.valueOf(9), after.getInt("AvailableTurns").get());
	}

	@Test
	public void anUpgradeBuiltAfterTheNumbersWereSetStillAddsToThem ()
		throws URISyntaxException, IOException {

		// Order matters within one apply: the game's own arithmetic runs on
		// whatever the numbers are at the time the upgrade goes up.
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.setNumber("Prestige", 10)
			, StrongholdManager.Change.addUpgrade("EasternBarbican"))));

		assertEquals(Integer.valueOf(11), stronghold(saveDir).getInt("Prestige").get());
	}

	@Test
	public void buildingUpgradesRaisesCapacityToAtLeastItemCount () throws Exception {
		final File saveDir = setupSave();
		assertTrue(new StrongholdManager(saveDir).apply(Arrays.asList(
			StrongholdManager.Change.activate(true)
			, StrongholdManager.Change.addUpgrade("EasternBarbican")
			, StrongholdManager.Change.addUpgrade("MainKeep"))));

		final uk.me.mantas.eternity.save.model.SaveModel save =
			uk.me.mantas.eternity.save.model.SaveModel.of(
				new PacketDeserializer(new File(saveDir, "MobileObjects.save")).deserialize().get());
		final uk.me.mantas.eternity.serializer.properties.CollectionProperty list =
			(uk.me.mantas.eternity.serializer.properties.CollectionProperty)
				save.inGameGlobal().get().component("Stronghold").get().variable("m_upgradesBuilt").get();
		final int capacity = (Integer) list.<uk.me.mantas.eternity.serializer.properties.SimpleProperty>findProperty("Capacity").get().value;
		assertTrue("Capacity " + capacity + " must be >= items " + list.items.size(),
			capacity >= list.items.size());
	}
}
