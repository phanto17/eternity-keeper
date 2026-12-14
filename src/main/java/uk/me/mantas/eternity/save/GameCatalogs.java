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

package uk.me.mantas.eternity.save;

/**
 * Coordinated lifecycle facade over all six game-install and extracted-data
 * catalogs ({@link GameText}, {@link ItemCatalog}, {@link AbilityCatalog},
 * {@link StrongholdCatalog}, {@link IdentityCatalog}, {@link PortraitCatalog}).
 *
 * <p>Every settings change, language change, or completed game-data extraction
 * resets all six through this single entry point so no catalog can drift stale.
 */
public final class GameCatalogs {
	private GameCatalogs () {}

	/** Clears every cached catalog so the next lookup reloads from disk. */
	public static synchronized void resetAll () {
		GameText.reset();
		ItemCatalog.reset();
		AbilityCatalog.reset();
		StrongholdCatalog.reset();
		IdentityCatalog.reset();
		PortraitCatalog.reset();
	}

	/** Test helper: pins all six catalogs to empty instances. */
	public static synchronized void useNone () {
		GameText.useNoText();
		ItemCatalog.useNoCatalog();
		AbilityCatalog.useNoCatalog();
		StrongholdCatalog.useNoCatalog();
		IdentityCatalog.useNoCatalog();
		PortraitCatalog.useNoCatalog();
	}
}
