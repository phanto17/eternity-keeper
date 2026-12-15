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

import java.util.Objects;

/**
 * Immutable runtime value for a C# enum declared in {@code wire-schema.json}
 * without a dedicated Java {@code enum} class. Preserves the C# schema key,
 * the UI structure type key, the constant name, and the exact 32-bit wire code.
 */
public final class WireEnumValue {
	private final String schemaKey;
	private final String typeKey;
	private final String name;
	private final int code;

	public WireEnumValue (
		final String schemaKey, final String typeKey, final String name, final int code) {

		this.schemaKey = schemaKey;
		this.typeKey = typeKey;
		this.name = name;
		this.code = code;
	}

	public String schemaKey () {
		return schemaKey;
	}

	public String typeKey () {
		return typeKey;
	}

	public String name () {
		return name;
	}

	public int code () {
		return code;
	}

	@Override
	public String toString () {
		return name;
	}

	@Override
	public boolean equals (final Object other) {
		if (this == other) {
			return true;
		}

		if (!(other instanceof WireEnumValue)) {
			return false;
		}

		final WireEnumValue that = (WireEnumValue) other;
		return code == that.code && Objects.equals(schemaKey, that.schemaKey);
	}

	@Override
	public int hashCode () {
		return Objects.hash(schemaKey, code);
	}
}
