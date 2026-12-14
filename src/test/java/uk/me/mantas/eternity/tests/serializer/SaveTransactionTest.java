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

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Test;
import uk.me.mantas.eternity.EKUtils;
import uk.me.mantas.eternity.serializer.DeserializedPackets;
import uk.me.mantas.eternity.serializer.PacketDeserializer;
import uk.me.mantas.eternity.serializer.SaveTransaction;
import uk.me.mantas.eternity.serializer.SharpSerializer;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.tests.TestHarness;
import uk.me.mantas.eternity.tests.save.ShortReadTest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Multi-file atomic commits for serialized packet files: validate all, stage all
 * to sibling temp files, snapshot all for Undo, then move all into place with
 * rollback and temp cleanup on failure.
 */
public class SaveTransactionTest extends TestHarness {
	@After
	public void resetHooks () {
		SharpSerializer.resetDefaultFactory();
	}

	private File copyFixture (final File dir, final String name) throws Exception {
		final File source = new File(getClass().getResource("/MobileObjects.save").toURI());
		final File target = new File(dir, name);
		FileUtils.copyFile(source, target);
		return target;
	}

	private static DeserializedPackets read (final File file) throws Exception {
		return new PacketDeserializer(file).deserialize()
			.orElseThrow(() -> new AssertionError("could not read " + file));
	}

	private static List<String> tempFiles (final File dir) {
		final String[] names = dir.list((d, name) ->
			name.endsWith(".writing") || name.endsWith(".rollback"));
		return names == null ? Collections.emptyList() : Arrays.asList(names);
	}

	@Test
	public void commitsMultipleFilesAtomicallyWithNoTempLeftovers () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File first = copyFixture(dir, "A.lvl");
		final File second = copyFixture(dir, "B.lvl");

		final DeserializedPackets p1 = read(first);
		final DeserializedPackets p2 = read(second);
		final int before1 = p1.getPackets().size();
		final int before2 = p2.getPackets().size();
		p1.setPackets(new ArrayList<>(p1.getPackets().subList(0, before1 - 1)));
		p2.setPackets(new ArrayList<>(p2.getPackets().subList(0, before2 - 2)));

		final List<String> snapshotted = new ArrayList<>();
		DeserializedPackets.setBeforeReplace(target -> snapshotted.add(target.getName()));

		new SaveTransaction()
			.put(first, p1)
			.put(second, p2)
			.commit();

		assertEquals(before1 - 1, read(first).getPackets().size());
		assertEquals(before2 - 2, read(second).getPackets().size());
		assertEquals(Arrays.asList("A.lvl", "B.lvl"), snapshotted);
		assertTrue("no staging or rollback files left behind", tempFiles(dir).isEmpty());
	}

	@Test
	public void validationFailureOnSecondFileTouchesNeitherFile () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File first = copyFixture(dir, "A.lvl");
		final File second = copyFixture(dir, "B.lvl");
		final byte[] originalFirst = FileUtils.readFileToByteArray(first);

		// Make B a short-read so checkWritable refuses it.
		final byte[] cutSecond = ShortReadTest.cutShort(second, "Global(Clone)");
		final DeserializedPackets p1 = read(first);
		final DeserializedPackets p2 = new PacketDeserializer(second)
			.deserializeEvenIfShort().get();

		p1.setPackets(new ArrayList<>(p1.getPackets().subList(0, p1.getPackets().size() - 1)));

		final AtomicInteger snapshots = new AtomicInteger();
		DeserializedPackets.setBeforeReplace(target -> snapshots.incrementAndGet());

		final Map<File, DeserializedPackets> batch = new LinkedHashMap<>();
		batch.put(first, p1);
		batch.put(second, p2);

		try {
			SaveTransaction.replaceAll(batch);
			fail("expected WriteRefusedException");
		} catch (final WriteRefusedException expected) {
			// expected
		}

		assertArrayEquals("first file untouched", originalFirst, FileUtils.readFileToByteArray(first));
		assertArrayEquals("second file untouched", cutSecond, FileUtils.readFileToByteArray(second));
		assertEquals("beforeReplace not invoked when validation refuses", 0, snapshots.get());
		assertTrue(tempFiles(dir).isEmpty());
	}

	@Test
	public void writeFailureOnSecondFileLeavesFirstUntouchedAndCleansStaging () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File first = copyFixture(dir, "A.lvl");
		final File second = copyFixture(dir, "B.lvl");
		final byte[] originalFirst = FileUtils.readFileToByteArray(first);
		final byte[] originalSecond = FileUtils.readFileToByteArray(second);

		final DeserializedPackets p1 = read(first);
		final DeserializedPackets p2 = read(second);
		p1.setPackets(new ArrayList<>(p1.getPackets().subList(0, p1.getPackets().size() - 1)));

		SharpSerializer.setDefaultFactory(path -> {
			if (new File(path).getName().startsWith("B.lvl.")) {
				return new SharpSerializer(path) {
					@Override
					public void serializeAll (final Property count, final List<Property> packets)
						throws IOException {

						throw new IOException("simulated disk full on B.lvl");
					}
				};
			}
			return new SharpSerializer(path);
		});

		final AtomicInteger snapshots = new AtomicInteger();
		DeserializedPackets.setBeforeReplace(target -> snapshots.incrementAndGet());

		try {
			new SaveTransaction()
				.put(first, p1)
				.put(second, p2)
				.commit();
			fail("expected IOException");
		} catch (final IOException expected) {
			assertTrue(expected.getMessage().contains("simulated disk full"));
		}

		assertArrayEquals("first file untouched when second fails staging"
			, originalFirst, FileUtils.readFileToByteArray(first));
		assertArrayEquals("second file untouched"
			, originalSecond, FileUtils.readFileToByteArray(second));
		assertEquals("beforeReplace runs only after every file is staged", 0, snapshots.get());
		assertTrue("all staging siblings cleaned up", tempFiles(dir).isEmpty());
	}

	@Test
	public void undoSnapshotFailureOnSecondFileLeavesFirstUntouched () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File first = copyFixture(dir, "A.lvl");
		final File second = copyFixture(dir, "B.lvl");
		final byte[] originalFirst = FileUtils.readFileToByteArray(first);
		final byte[] originalSecond = FileUtils.readFileToByteArray(second);

		final DeserializedPackets p1 = read(first);
		final DeserializedPackets p2 = read(second);
		p1.setPackets(new ArrayList<>(p1.getPackets().subList(0, p1.getPackets().size() - 1)));

		DeserializedPackets.setBeforeReplace(target -> {
			if ("B.lvl".equals(target.getName())) {
				throw new IOException("cannot record undo for B.lvl");
			}
		});

		try {
			new SaveTransaction()
				.put(first, p1)
				.put(second, p2)
				.commit();
			fail("expected IOException");
		} catch (final IOException expected) {
			assertTrue(expected.getMessage().contains("B.lvl"));
		}

		assertArrayEquals(originalFirst, FileUtils.readFileToByteArray(first));
		assertArrayEquals(originalSecond, FileUtils.readFileToByteArray(second));
		assertTrue(tempFiles(dir).isEmpty());
	}

	@Test
	public void moveFailureOnSecondFileRollsBackFirstFile () throws Exception {
		final File dir = EKUtils.createTempDir(PREFIX).get();
		final File first = copyFixture(dir, "A.lvl");
		final File second = copyFixture(dir, "B.lvl");
		final byte[] originalFirst = FileUtils.readFileToByteArray(first);

		final DeserializedPackets p1 = read(first);
		final DeserializedPackets p2 = read(second);
		p1.setPackets(new ArrayList<>(p1.getPackets().subList(0, p1.getPackets().size() - 1)));

		// Turn B.lvl into a non-empty directory right before moves start so moving
		// B.lvl's staged file over it fails after A.lvl has already been moved.
		DeserializedPackets.setBeforeReplace(target -> {
			if ("B.lvl".equals(target.getName())) {
				assertTrue(target.delete());
				assertTrue(target.mkdir());
				FileUtils.writeStringToFile(new File(target, "blocker"), "x", StandardCharsets.UTF_8);
			}
		});

		try {
			new SaveTransaction()
				.put(first, p1)
				.put(second, p2)
				.commit();
			fail("expected IOException when second move fails");
		} catch (final IOException expected) {
			// expected
		}

		assertArrayEquals("first file must be rolled back to its exact original bytes"
			, originalFirst, FileUtils.readFileToByteArray(first));
		assertTrue("no staging or rollback files left behind", tempFiles(dir).isEmpty());
	}
}
