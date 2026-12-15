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

package uk.me.mantas.eternity.io;

import java.io.File;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/**
 * Atomic sibling-file helpers shared across the serializer, save managers,
 * settings, and edit history.
 */
public final class AtomicFiles {
	// On Windows, real-time AV / search indexing can briefly hold a handle on
	// a newly written temp file or target for a few tens of milliseconds.
	private static final int ACCESS_DENIED_RETRIES = 6;
	private static final long ACCESS_DENIED_BACKOFF_MS = 25L;

	private AtomicFiles () {}

	/**
	 * Replaces {@code to} with {@code from}, attempting an atomic move first
	 * and falling back to a plain replacing move when the filesystem does not
	 * support atomic moves across the target paths.
	 */
	public static void moveReplace (final File from, final File to) throws IOException {
		moveReplace(from.toPath(), to.toPath());
	}

	/** Replaces {@code to} with {@code from}, atomic when supported. */
	public static void moveReplace (final Path from, final Path to) throws IOException {
		for (int attempt = 0; ; attempt++) {
			try {
				try {
					Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				} catch (final AtomicMoveNotSupportedException e) {
					Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
				}
				return;
			} catch (final AccessDeniedException e) {
				if (attempt >= ACCESS_DENIED_RETRIES) {
					throw e;
				}

				try {
					Thread.sleep(ACCESS_DENIED_BACKOFF_MS);
				} catch (final InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	/**
	 * Returns a non-existent temporary sibling path beside {@code target}
	 * (same directory so moves stay on the same filesystem).
	 */
	public static File siblingTemp (final File target, final String suffix) {
		final File parent = target.getAbsoluteFile().getParentFile();
		final String token = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
		return new File(parent, target.getName() + "." + token + suffix);
	}
}
