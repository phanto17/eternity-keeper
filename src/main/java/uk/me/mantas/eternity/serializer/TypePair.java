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

package uk.me.mantas.eternity.serializer;

import java.util.Objects;

/**
 * Type metadata carried on a {@link uk.me.mantas.eternity.serializer.properties.Property}
 * node: the Java runtime class (for primitives, containers, and domain enums),
 * the exact raw C# wire type string for byte-identical re-serialization, and
 * the normalized {@link WireSchema} key used for declarative field/enum lookup.
 */
public class TypePair {
	public Class type;
	public String cSharpType;
	public String schemaKey;

	public TypePair (final Class type, final String cSharpType) {
		this(type, cSharpType, WireSchema.schemaKeyFor(type, cSharpType));
	}

	public TypePair (final Class type, final String cSharpType, final String schemaKey) {
		this.type = type;
		this.cSharpType = cSharpType;
		this.schemaKey = schemaKey;
	}

	/** Builds a {@link TypePair} for a declarative {@link WireSchema} key. */
	public static TypePair of (final String schemaKey, final String cSharpType) {
		return WireSchema.typePair(schemaKey, cSharpType);
	}

	// cSharpType is legitimately null for some properties -- PartyManager builds
	// a Variables dictionary with one -- and comparing such a pair used to
	// throw. hashCode was also missing, so equal pairs hashed apart.
	@Override
	public boolean equals (final Object obj) {
		if (!(obj instanceof TypePair)) {
			return false;
		}

		final TypePair other = (TypePair) obj;
		return other.type == type
			&& Objects.equals(other.cSharpType, cSharpType)
			&& Objects.equals(other.schemaKey, schemaKey);
	}

	@Override
	public int hashCode () {
		return Objects.hash(type, cSharpType, schemaKey);
	}
}
