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
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.save.PartyManager;
import uk.me.mantas.eternity.save.model.Component;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.save.model.ValueList;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.tests.TestHarness;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.*;

import static org.junit.Assert.*;

public class PartyManagerTest extends TestHarness {
	private static final String PLAYER_GUID = "09517a0d-4fec-407c-a749-a531f3be64e0";
	private static final String COMPANION_GUID = "b1a7e809-0000-0000-0000-000000000000";
	private static final String STRONGHOLD_LEVEL = "AR_0604_Stronghold_Great_Hall";

	private File setupSave () throws URISyntaxException, IOException {
		final Optional<File> workingDir = EKUtils.createTempDir(PREFIX);
		assertTrue(workingDir.isPresent());
		final File saveDir = new File(workingDir.get(), "target.savegame");
		assertTrue(saveDir.mkdir());

		final File resources = new File(getClass().getResource("/").toURI());
		FileUtils.copyFileToDirectory(new File(resources, "MobileObjects.save"), saveDir);
		return saveDir;
	}

	private DeserializedPackets deserialize (final File saveDir)
		throws IOException {

		final Optional<DeserializedPackets> deserialized =
			new PacketDeserializer(new File(saveDir, "MobileObjects.save")).deserialize();

		assertTrue(deserialized.isPresent());
		return deserialized.get();
	}

	private SaveObject findByID (
		final List<Property> packets
		, final String objectID) {

		return SaveModel.of(packets).objects().stream()
			.filter(p -> objectID.equals(p.id())
				&& (p.name() == null || !p.name().endsWith("_stored")))
			.findFirst().orElse(null);
	}

	private Optional<SaveObject> findRecordFor (
		final List<Property> packets
		, final String characterID) {

		return SaveModel.of(packets).objects().stream()
			.filter(p -> p.name() != null && p.name().endsWith("_stored"))
			.filter(p -> p.component("StoredCharacterInfo")
				.flatMap(info -> info.get("GUID"))
				.map(String::valueOf)
				.map(characterID::equals)
				.orElse(false))
			.findFirst();
	}

	private List<String> storedGuidList (final List<Property> packets) {
		return SaveModel.of(packets).inGameGlobal()
			.flatMap(p -> p.component("Stronghold"))
			.flatMap(stronghold -> stronghold.valueList("SerializedStoredGuids"))
			.map(ValueList::strings)
			.orElseGet(ArrayList::new);
	}

	@Test
	public void dismissMovesCompanionToStronghold ()
		throws URISyntaxException
		, IOException {

		final File saveDir = setupSave();
		final int originalCount = (int) deserialize(saveDir).getCount().obj;

		final PartyManager manager = new PartyManager(saveDir);
		final Map<String, Boolean> desired = new LinkedHashMap<>();
		desired.put(COMPANION_GUID, false);

		assertTrue(manager.apply(desired));

		final DeserializedPackets modified = deserialize(saveDir);
		final List<Property> packets = modified.getPackets();

		// One new packet: the "_stored" roster record.
		assertEquals(originalCount + 1, (int) modified.getCount().obj);
		assertEquals(originalCount + 1, packets.size());

		// The companion physically moved to the Great Hall and traded her
		// PartyMemberAI for a plain AIPackageController.
		final SaveObject calisca = findByID(packets, COMPANION_GUID);
		assertNotNull(calisca);
		assertEquals(STRONGHOLD_LEVEL, calisca.levelName());
		assertFalse(calisca.component("PartyMemberAI").isPresent());
		assertTrue(calisca.component("AIPackageController").isPresent());

		// Stored characters are packed away: the save was not made in the
		// stronghold level, so the game must not try to spawn her locally.
		assertEquals(Boolean.TRUE, calisca.get("Packed").get());

		final Component ai = calisca.component("AIPackageController").get();
		assertEquals(Boolean.TRUE, ai.getBoolean("IsActive").get());
		assertEquals(Boolean.FALSE, ai.getBoolean("Patroller").get());

		// The record points back at her and is listed in the stronghold.
		final Optional<SaveObject> record = findRecordFor(packets, COMPANION_GUID);
		assertTrue(record.isPresent());

		final Component info = record.get().component("StoredCharacterInfo").get();
		assertEquals("Calisca", info.getString("DisplayName").get());
		assertEquals("Calisca", String.valueOf(info.get("NamedCompanion").get()));

		final List<String> stored = storedGuidList(packets);
		assertEquals(1, stored.size());
		assertEquals(record.get().id(), stored.get(0));

		// The record also carries a matching InstanceID.
		final Component instance = record.get().component("InstanceID").get();
		assertEquals(record.get().id(), String.valueOf(instance.get("Guid").get()));
	}

	@Test
	public void recruitRestoresDismissedCompanion ()
		throws URISyntaxException
		, IOException {

		final File saveDir = setupSave();
		final int originalCount = (int) deserialize(saveDir).getCount().obj;

		final PartyManager manager = new PartyManager(saveDir);
		final Map<String, Boolean> dismiss = new LinkedHashMap<>();
		dismiss.put(COMPANION_GUID, false);
		assertTrue(manager.apply(dismiss));

		final Map<String, Boolean> recruit = new LinkedHashMap<>();
		recruit.put(COMPANION_GUID, true);
		assertTrue(new PartyManager(saveDir).apply(recruit));

		final DeserializedPackets modified = deserialize(saveDir);
		final List<Property> packets = modified.getPackets();

		// The record is gone again and the counts are back to the original.
		assertEquals(originalCount, (int) modified.getCount().obj);
		assertEquals(originalCount, packets.size());
		assertFalse(findRecordFor(packets, COMPANION_GUID).isPresent());
		assertTrue(storedGuidList(packets).isEmpty());

		// She is back in the party, standing exactly on the player (a
		// guaranteed-valid spawn position), unpacked so the game spawns her.
		final SaveObject calisca = findByID(packets, COMPANION_GUID);
		final SaveObject player = findByID(packets, PLAYER_GUID);
		assertNotNull(calisca);
		assertEquals(player.levelName(), calisca.levelName());
		assertEquals(player.location().x, calisca.location().x, 1e-4);
		assertEquals(player.location().y, calisca.location().y, 1e-4);
		assertEquals(player.location().z, calisca.location().z, 1e-4);
		assertEquals(Boolean.FALSE, calisca.get("Packed").get());
		assertFalse(calisca.component("AIPackageController").isPresent());

		final Optional<Component> ai = calisca.component("PartyMemberAI");
		assertTrue(ai.isPresent());
		assertEquals(Boolean.TRUE, ai.get().getBoolean("IsActiveInParty").get());
		assertEquals(Boolean.TRUE, ai.get().getBoolean("IsInSlot").get());

		final int slot = ai.get().getInt("AssignedSlot").get();
		assertTrue(slot > 0 && slot < 6);
	}

	@Test
	public void mainCharacterCannotBeDismissed ()
		throws URISyntaxException
		, IOException {

		final File saveDir = setupSave();
		final PartyManager manager = new PartyManager(saveDir);
		final Map<String, Boolean> desired = new LinkedHashMap<>();
		desired.put(PLAYER_GUID, false);

		assertFalse(manager.apply(desired));
	}

	@Test
	public void aCharacterTheSaveDoesNotHaveIsRefusedWithoutTouchingTheFile ()
		throws URISyntaxException
		, IOException {

		// A companion the game has deleted outright shows up in the character
		// list under a synthetic "dead:<name>" id so it can be resurrected.
		// That id is not an ObjectID and there is nothing to recruit; the
		// party dialog must never send one, and if it does the save has to
		// come through untouched rather than half-applied.
		final File saveDir = setupSave();
		final byte[] before =
			FileUtils.readFileToByteArray(new File(saveDir, "MobileObjects.save"));

		final Map<String, Boolean> desired = new LinkedHashMap<>();
		desired.put("dead:Eder", true);

		assertFalse(new PartyManager(saveDir).apply(desired));
		assertArrayEquals(
			before, FileUtils.readFileToByteArray(
				new File(saveDir, "MobileObjects.save")));
	}

	@Test
	public void oneUnknownCharacterDoesNotDiscardTheRestOfTheBatch ()
		throws URISyntaxException
		, IOException {

		// The dialog sends every change at once. Refusing the whole batch on
		// one bad id would silently throw away the edits that were fine, so
		// the check happens before anything is written.
		final File saveDir = setupSave();
		final Map<String, Boolean> desired = new LinkedHashMap<>();
		desired.put(COMPANION_GUID, false);   // a real dismissal
		desired.put("dead:Eder", true);       // and one that cannot work

		assertFalse(new PartyManager(saveDir).apply(desired));

		// Calisca must still be in the party: nothing was applied.
		final DeserializedPackets packets = deserialize(saveDir);
		final Optional<SaveObject> calisca = SaveModel.of(packets).object(COMPANION_GUID);

		assertTrue(calisca.isPresent());
		assertTrue(new PartyManager(saveDir).isInParty(calisca.get().property()));
	}

	@Test
	public void noopWhenAlreadyInDesiredState ()
		throws URISyntaxException
		, IOException {

		final File saveDir = setupSave();
		final byte[] before =
			FileUtils.readFileToByteArray(new File(saveDir, "MobileObjects.save"));

		final PartyManager manager = new PartyManager(saveDir);
		final Map<String, Boolean> desired = new LinkedHashMap<>();
		desired.put(COMPANION_GUID, true); // Calisca is already in the party.

		assertTrue(manager.apply(desired));

		final byte[] after =
			FileUtils.readFileToByteArray(new File(saveDir, "MobileObjects.save"));
		assertArrayEquals(before, after);
	}
}
