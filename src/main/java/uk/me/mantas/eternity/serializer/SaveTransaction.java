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

package uk.me.mantas.eternity.serializer;

import uk.me.mantas.eternity.io.AtomicFiles;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Atomic all-or-nothing commit across one or more packet files.
 *
 * <p>Every file in the batch is validated ({@link DeserializedPackets#checkWritable})
 * before any disk I/O begins, every file is serialized to a sibling {@code .writing}
 * temp file before any Undo snapshot or target replacement happens, every target is
 * handed to {@link DeserializedPackets.BeforeReplace} before any target is moved, and
 * for multi-file batches pre-commit copies allow rolling back earlier moves if a later
 * move fails. All temporary files are always cleaned up.
 */
public final class SaveTransaction {
	private final Map<File, DeserializedPackets> entries = new LinkedHashMap<>();

	public SaveTransaction put (final File target, final DeserializedPackets packets) {
		Objects.requireNonNull(target, "target");
		Objects.requireNonNull(packets, "packets");
		entries.put(target, packets);
		return this;
	}

	public static void replaceAll (final Map<File, DeserializedPackets> files) throws IOException {
		if (files == null || files.isEmpty()) {
			return;
		}

		final SaveTransaction tx = new SaveTransaction();
		for (final Map.Entry<File, DeserializedPackets> entry : files.entrySet()) {
			tx.put(entry.getKey(), entry.getValue());
		}

		tx.commit();
	}

	public void commit () throws IOException {
		if (entries.isEmpty()) {
			return;
		}

		// Phase 1: Validate every file before touching disk.
		for (final Map.Entry<File, DeserializedPackets> entry : entries.entrySet()) {
			entry.getValue().checkWritable(entry.getKey().getName());
		}

		final List<Staged> staged = new ArrayList<>(entries.size());
		try {
			// Phase 2: Serialize every file into a sibling temp file.
			for (final Map.Entry<File, DeserializedPackets> entry : entries.entrySet()) {
				final File target = entry.getKey();
				final File directory = target.getAbsoluteFile().getParentFile();
				final File writing = File.createTempFile(target.getName() + ".", ".writing", directory);
				final Staged item = new Staged(target, writing);
				staged.add(item);

				entry.getValue().write(writing, SerializerFormat.PRESERVE);
				if (writing.length() < 1) {
					throw new IOException("Nothing was written for " + target.getName());
				}
			}

			// Phase 3: Notify Undo snapshots for every target before replacing any.
			for (final Staged item : staged) {
				DeserializedPackets.keepForUndo(item.target);
			}

			// For multi-file batches, keep pre-commit copies so a move failure on file N
			// can restore files 0..N-1.
			if (staged.size() > 1) {
				for (final Staged item : staged) {
					if (item.target.isFile()) {
						final File directory = item.target.getAbsoluteFile().getParentFile();
						item.rollback = File.createTempFile(
							item.target.getName() + ".", ".rollback", directory);
						Files.copy(
							item.target.toPath(), item.rollback.toPath()
							, StandardCopyOption.REPLACE_EXISTING);
					}
				}
			}

			// Phase 4: Move all staged files into place, rolling back on any failure.
			int moved = 0;
			try {
				for (final Staged item : staged) {
					AtomicFiles.moveReplace(item.writing, item.target);
					moved++;
				}
			} catch (final IOException | RuntimeException | Error failure) {
				for (int i = moved - 1; i >= 0; i--) {
					final Staged prior = staged.get(i);
					if (prior.rollback != null && prior.rollback.exists()) {
						try {
							AtomicFiles.moveReplace(prior.rollback, prior.target);
						} catch (final IOException rollbackFailure) {
							failure.addSuppressed(rollbackFailure);
						}
					}
				}

				throw failure;
			}
		} finally {
			for (final Staged item : staged) {
				deleteQuietly(item.writing);
				deleteQuietly(item.rollback);
			}
		}
	}

	private static void deleteQuietly (final File file) {
		if (file != null && file.exists() && !file.delete()) {
			file.deleteOnExit();
		}
	}

	private static final class Staged {
		final File target;
		final File writing;
		File rollback;

		Staged (final File target, final File writing) {
			this.target = target;
			this.writing = writing;
		}
	}
}
