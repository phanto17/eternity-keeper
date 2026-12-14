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

package uk.me.mantas.eternity.handlers;

import org.cef.callback.CefQueryCallback;
import uk.me.mantas.eternity.save.IdentityCatalog;

/**
 * Serves what each identity choice does to the character sheet.
 *
 * <p>It is a handler rather than part of the opener's reply for two reasons:
 * the table is the same for every save, so it is worth fetching once and
 * keeping; and the opener's reply already has a size ceiling that a
 * full-party save gets uncomfortably close to.
 */
public class GetIdentityEffects extends BridgeHandler {
	public GetIdentityEffects () {
		super(Lane.WORKER);
	}

	@Override
	protected void handle (final String request, final CefQueryCallback callback) {
		callback.success(IdentityCatalog.getInstance().asJSON().toString());
	}
}
