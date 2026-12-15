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

import com.google.common.primitives.UnsignedInteger;
import org.apache.commons.io.IOUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.game.AIController;
import uk.me.mantas.eternity.game.CharacterStats;
import uk.me.mantas.eternity.game.CompanionNames;
import uk.me.mantas.eternity.game.DatabaseString;
import uk.me.mantas.eternity.game.GameDifficulty;
import uk.me.mantas.eternity.game.GenericAbility;
import uk.me.mantas.eternity.game.Religion;
import uk.me.mantas.eternity.game.StrongholdUpgrade;
import uk.me.mantas.eternity.game.UnityEngine;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Declarative schema of the Polenter SharpSerializer wire types used by Pillars
 * of Eternity saves. Replaces reflective {@code game/*} mirror POJO field lookup
 * and Guava classpath scanning with {@code /wire-schema.json} plus a small set
 * of domain Java enums actually consumed by application logic.
 */
public final class WireSchema {
	private static final Logger logger = Logger.getLogger(WireSchema.class);

	public static final String OBJECT_PACKET = "ObjectPersistencePacket";
	public static final String COMPONENT_PACKET = "ComponentPersistencePacket";
	public static final String COMPONENT_PACKET_ARRAY = "ComponentPersistencePacket[]";
	public static final String ETERNITY_DATE_TIME = "EternityDateTime";
	public static final String ETERNITY_TIME_INTERVAL = "EternityTimeInterval";
	public static final String STRONGHOLD_GUEST_HIRELING = "StrongholdGuestHireling";
	public static final String VECTOR3 = "UnityEngine.Vector3";

	private static final String RESOURCE_PATH = "/wire-schema.json";
	private static final Pattern GENERIC_ARITY_PATTERN = Pattern.compile("`\\d");

	private static final String MODULE_PREFIX = ", ";
	public static final String NEW_TYPE_MODULE = "UnityEngine.CoreModule";
	private static final String OLD_TYPE_MODULE = "UnityEngine";
	private static final Pattern NEW_MODULE_PATTERN =
		Pattern.compile(MODULE_PREFIX + NEW_TYPE_MODULE);

	private static final Map<String, String> COMPATIBLE_TYPE_CACHE = new ConcurrentHashMap<>();
	private static final Map<String, String> NORMALIZED_KEY_CACHE = new ConcurrentHashMap<>();
	private static final Map<String, Class<?>> PRIMITIVES_AND_CONTAINERS = new HashMap<>();
	private static final Map<Class<?>, String> JAVA_TO_SCHEMA_KEY = new HashMap<>();
	private static final Map<String, Class<? extends Enum<?>>> DOMAIN_ENUMS = new HashMap<>();
	private static final Map<String, Map<String, String>> STRUCT_FIELDS;
	private static final Map<String, EnumDescriptor> ENUMS;
	private static final Map<String, String> ALIASES;

	private static final class EnumDescriptor {
		final String schemaKey;
		final String typeKey;
		final Class<? extends Enum<?>> javaEnumClass;
		final List<String> names;
		final Map<Integer, Object> byCode;
		final Map<String, Object> byName;

		EnumDescriptor (
			final String schemaKey
			, final String typeKey
			, final Class<? extends Enum<?>> javaEnumClass
			, final List<String> names
			, final Map<Integer, Object> byCode
			, final Map<String, Object> byName) {

			this.schemaKey = schemaKey;
			this.typeKey = typeKey;
			this.javaEnumClass = javaEnumClass;
			this.names = Collections.unmodifiableList(names);
			this.byCode = Collections.unmodifiableMap(byCode);
			this.byName = Collections.unmodifiableMap(byName);
		}
	}

	static {
		registerBuiltins();
		final JSONObject root = loadJson();

		final Map<String, String> loadedAliases = new HashMap<>();
		final JSONObject aliasesJson = root.optJSONObject("aliases");
		if (aliasesJson != null) {
			for (final String key : aliasesJson.keySet()) {
				loadedAliases.put(key, aliasesJson.getString(key));
			}
		}
		ALIASES = Collections.unmodifiableMap(loadedAliases);

		final Map<String, Map<String, String>> loadedStructs = new HashMap<>();
		final JSONObject structsJson = root.getJSONObject("structs");
		for (final String structKey : structsJson.keySet()) {
			final JSONObject fieldsJson = structsJson.getJSONObject(structKey);
			final Map<String, String> fields = new HashMap<>(fieldsJson.length() * 2);
			for (final String fieldName : fieldsJson.keySet()) {
				fields.put(fieldName, fieldsJson.getString(fieldName));
			}
			loadedStructs.put(structKey, Collections.unmodifiableMap(fields));
		}
		STRUCT_FIELDS = Collections.unmodifiableMap(loadedStructs);

		final Map<String, EnumDescriptor> loadedEnums = new LinkedHashMap<>();
		final JSONObject enumsJson = root.getJSONObject("enums");
		for (final String enumKey : enumsJson.keySet()) {
			loadedEnums.put(enumKey, buildEnumDescriptor(enumKey, enumsJson.getJSONObject(enumKey)));
		}
		ENUMS = Collections.unmodifiableMap(loadedEnums);
	}

	private WireSchema () {}

	private static void registerBuiltins () {
		registerBuiltin("System.Boolean", boolean.class, Boolean.class);
		registerBuiltin("System.Int32", int.class, Integer.class);
		registerBuiltin("System.Single", float.class, Float.class);
		registerBuiltin("System.Double", double.class, Double.class);
		registerBuiltin("System.Byte", byte.class, Byte.class);
		registerBuiltin("System.Int16", short.class, Short.class);
		registerBuiltin("System.Int64", long.class, Long.class);
		registerBuiltin("System.Char", char.class, Character.class);
		registerBuiltin("System.String", String.class);
		registerBuiltin("System.Guid", UUID.class);
		registerBuiltin("System.UInt32", UnsignedInteger.class);
		registerBuiltin("System.Object", Object.class);

		registerBuiltin("System.Boolean[]", Boolean[].class, boolean[].class);
		registerBuiltin("System.Byte[]", Byte[].class, byte[].class);
		registerBuiltin("System.Int32[]", Integer[].class, int[].class);
		registerBuiltin("System.Int32[][]", Integer[][].class, int[][].class);
		registerBuiltin("System.Single[]", Float[].class, float[].class);
		registerBuiltin("System.String[]", String[].class);

		registerBuiltin("System.Collections.Generic.Dictionary", HashMap.class, Map.class);
		registerBuiltin("System.Collections.Generic.List", CSharpCollection.class, List.class);
		registerBuiltin("System.Collections.Generic.SortedList", SortedList.class);
		registerBuiltin("System.Collections.Hashtable", Hashtable.class);

		// Keep Vector3 mapped so SaveObject.Builder and tests using Vector3.class stay seamless.
		registerBuiltin(VECTOR3, UnityEngine.Vector3.class);

		registerDomainEnum("AIController+AISummonType", AIController.AISummonType.class);
		registerDomainEnum("AIController+AggressionType", AIController.AggressionType.class);
		registerDomainEnum("CharacterStats+Race", CharacterStats.Race.class);
		registerDomainEnum("CharacterStats+Subrace", CharacterStats.Subrace.class);
		registerDomainEnum("CharacterStats+Culture", CharacterStats.Culture.class);
		registerDomainEnum("CharacterStats+Class", CharacterStats.Class.class);
		registerDomainEnum("CharacterStats+Background", CharacterStats.Background.class);
		registerDomainEnum("CharacterStats+AttributeScoreType", CharacterStats.AttributeScoreType.class);
		registerDomainEnum("CharacterStats+SkillType", CharacterStats.SkillType.class);
		registerDomainEnum("CompanionNames+Companions", CompanionNames.Companions.class);
		registerDomainEnum("DatabaseString+StringTableType", DatabaseString.StringTableType.class);
		registerDomainEnum("GameDifficulty", GameDifficulty.class);
		registerDomainEnum("GenericAbility+AbilityType", GenericAbility.AbilityType.class);
		registerDomainEnum("Religion+Deity", Religion.Deity.class);
		registerDomainEnum("Religion+PaladinOrder", Religion.PaladinOrder.class);
		registerDomainEnum("StrongholdUpgrade+Type", StrongholdUpgrade.Type.class);
	}

	private static void registerBuiltin (final String schemaKey, final Class<?>... javaTypes) {
		PRIMITIVES_AND_CONTAINERS.put(schemaKey, javaTypes[0]);
		for (final Class<?> javaType : javaTypes) {
			JAVA_TO_SCHEMA_KEY.put(javaType, schemaKey);
		}
	}

	private static void registerDomainEnum (
		final String schemaKey, final Class<? extends Enum<?>> enumClass) {

		DOMAIN_ENUMS.put(schemaKey, enumClass);
		JAVA_TO_SCHEMA_KEY.put(enumClass, schemaKey);
	}

	private static JSONObject loadJson () {
		try (InputStream stream = WireSchema.class.getResourceAsStream(RESOURCE_PATH)) {
			if (stream == null) {
				throw new IllegalStateException("Missing required resource " + RESOURCE_PATH);
			}

			return new JSONObject(IOUtils.toString(stream, StandardCharsets.UTF_8));
		} catch (final IOException e) {
			throw new IllegalStateException("Unable to read " + RESOURCE_PATH, e);
		}
	}

	private static EnumDescriptor buildEnumDescriptor (
		final String schemaKey, final JSONObject spec) {

		final String typeKey = spec.getString("typeKey");
		final boolean explicit = spec.optBoolean("explicit", false);
		final JSONArray values = spec.getJSONArray("values");
		final Class<? extends Enum<?>> domainEnum = DOMAIN_ENUMS.get(schemaKey);

		final Map<String, Enum<?>> domainByName = new HashMap<>();
		if (domainEnum != null) {
			for (final Enum<?> constant : domainEnum.getEnumConstants()) {
				domainByName.put(constant.name(), constant);
			}
		}

		final List<String> names = new ArrayList<>(values.length());
		final Map<Integer, Object> byCode = new HashMap<>(values.length() * 2);
		final Map<String, Object> byName = new HashMap<>(values.length() * 2);

		for (int i = 0; i < values.length(); i++) {
			final String name;
			final int code;
			if (explicit) {
				final JSONArray pair = values.getJSONArray(i);
				name = pair.getString(0);
				code = pair.getInt(1);
			} else {
				name = values.getString(i);
				code = i;
			}

			names.add(name);
			final Object runtimeValue = domainEnum != null
				? domainByName.get(name)
				: new WireEnumValue(schemaKey, typeKey, name, code);

			if (runtimeValue == null) {
				throw new IllegalStateException(
					"Domain enum " + domainEnum.getName() + " is missing schema constant " + name);
			}

			byCode.put(code, runtimeValue);
			byName.put(name, runtimeValue);
		}

		return new EnumDescriptor(schemaKey, typeKey, domainEnum, names, byCode, byName);
	}

	/** Normalizes a full C# assembly-qualified type string to its short schema key. */
	public static String normalizeKey (final String rawCSharpType) {
		if (rawCSharpType == null) {
			return null;
		}

		return NORMALIZED_KEY_CACHE.computeIfAbsent(rawCSharpType, s -> {
			String key = GENERIC_ARITY_PATTERN.matcher(s).replaceAll("");
			final int bracketIndex = key.indexOf("[[");
			if (bracketIndex >= 0) {
				key = key.substring(0, bracketIndex);
			}

			final int commaIndex = key.indexOf(',');
			if (commaIndex >= 0) {
				key = key.substring(0, commaIndex);
			}

			return ALIASES.getOrDefault(key, key);
		});
	}

	/** Derives the schema key for a legacy {@code TypePair(Class, String)} pair. */
	public static String schemaKeyFor (final Class<?> javaType, final String rawCSharpType) {
		if (rawCSharpType != null && !rawCSharpType.isEmpty()) {
			return normalizeKey(rawCSharpType);
		}

		if (javaType == null || javaType == Object.class) {
			return null;
		}

		return JAVA_TO_SCHEMA_KEY.get(javaType);
	}

	/** Resolves a raw C# wire type header string into a {@link TypePair}. */
	public static TypePair resolveHeaderType (final String rawCSharpType) {
		if (rawCSharpType == null) {
			return null;
		}

		final String schemaKey = normalizeKey(rawCSharpType);
		final Class<?> javaType = resolveJavaClass(schemaKey);
		if (javaType == null) {
			logger.error("Unable to find schema entry corresponding to key '%s'.%n", schemaKey);
			return new TypePair(Object.class, rawCSharpType, schemaKey);
		}

		return new TypePair(javaType, rawCSharpType, schemaKey);
	}

	/** Returns the Java runtime class for a normalized schema key, or {@code null} if unknown. */
	public static Class<?> resolveJavaClass (final String rawOrNormalizedKey) {
		if (rawOrNormalizedKey == null) {
			return null;
		}

		final String key = ALIASES.getOrDefault(rawOrNormalizedKey, rawOrNormalizedKey);
		final Class<?> builtin = PRIMITIVES_AND_CONTAINERS.get(key);
		if (builtin != null) {
			return builtin;
		}

		final EnumDescriptor enumDesc = ENUMS.get(key);
		if (enumDesc != null) {
			return enumDesc.javaEnumClass != null ? enumDesc.javaEnumClass : WireEnumValue.class;
		}

		if (STRUCT_FIELDS.containsKey(key)) {
			return Object.class;
		}

		if (key.endsWith("[]")) {
			final String elementKey = key.substring(0, key.length() - 2);
			if (resolveJavaClass(elementKey) != null) {
				return Object[].class;
			}
		}

		return null;
	}

	/** Creates a {@link TypePair} for a normalized schema key and optional raw C# type string. */
	public static TypePair typePair (final String schemaKey, final String rawCSharpType) {
		final Class<?> resolved = resolveJavaClass(schemaKey);
		return new TypePair(resolved != null ? resolved : Object.class, rawCSharpType, schemaKey);
	}

	/** Looks up the declared schema key of {@code fieldName} on {@code ownerSchemaKey}. */
	public static Optional<String> fieldSchemaKey (
		final String ownerSchemaKey, final String fieldName) {

		if (ownerSchemaKey == null || fieldName == null) {
			return Optional.empty();
		}

		final Map<String, String> fields = STRUCT_FIELDS.get(ownerSchemaKey);
		if (fields == null) {
			return Optional.empty();
		}

		return Optional.ofNullable(fields.get(fieldName));
	}

	/** Returns an implicit-header {@link TypePair} for a declared struct field. */
	public static Optional<TypePair> fieldType (
		final String ownerSchemaKey, final String fieldName) {

		return fieldSchemaKey(ownerSchemaKey, fieldName)
			.map(fieldKey -> typePair(fieldKey, null));
	}

	public static boolean isEnum (final String schemaKey) {
		return schemaKey != null && ENUMS.containsKey(schemaKey);
	}

	public static boolean isDeclarativeEnum (final String schemaKey) {
		final EnumDescriptor desc = schemaKey != null ? ENUMS.get(schemaKey) : null;
		return desc != null && desc.javaEnumClass == null;
	}

	public static boolean hasStruct (final String schemaKey) {
		return schemaKey != null && STRUCT_FIELDS.containsKey(schemaKey);
	}

	/**
	 * Decodes an integer wire value for enum {@code schemaKey} into either its
	 * domain Java {@link Enum}, its {@link WireEnumValue}, or the raw
	 * {@link Integer} if the game wrote a constant unknown to this schema.
	 */
	public static Object decodeEnum (final String schemaKey, final int code) {
		final EnumDescriptor desc = ENUMS.get(schemaKey);
		if (desc != null) {
			final Object matched = desc.byCode.get(code);
			if (matched != null) {
				return matched;
			}
		}

		logger.error(
			"Tried to get enum value index #%d that didn't exist for enum %s, "
				+ "preserving the raw value.%n"
			, code, schemaKey);
		return code;
	}

	/** Looks up an enum constant (domain Java {@link Enum} or {@link WireEnumValue}) by name. */
	public static Optional<Object> enumByName (final String schemaKey, final String constantName) {
		final EnumDescriptor desc = schemaKey != null ? ENUMS.get(schemaKey) : null;
		if (desc == null || constantName == null) {
			return Optional.empty();
		}

		return Optional.ofNullable(desc.byName.get(constantName));
	}

	/** Looks up a {@link WireEnumValue} by schema key and constant name. */
	public static Optional<WireEnumValue> wireEnum (
		final String schemaKey, final String constantName) {

		return enumByName(schemaKey, constantName)
			.filter(v -> v instanceof WireEnumValue)
			.map(WireEnumValue.class::cast);
	}

	/** Encodes any domain Java {@link Enum} to its 32-bit C# wire code without reflection. */
	public static int enumCode (final Enum<?> value) {
		if (value instanceof DatabaseString.StringTableType) {
			return ((DatabaseString.StringTableType) value).n;
		}

		return value.ordinal();
	}

	/**
	 * Returns all enum constant name lists keyed by their UI structure type
	 * identifier (for {@code GetGameStructures}), covering both domain Java
	 * enums and declarative {@code wire-schema.json} enums.
	 */
	public static Map<String, List<String>> allEnumNamesByTypeKey () {
		final Map<String, List<String>> result = new LinkedHashMap<>(ENUMS.size() * 2);
		for (final EnumDescriptor desc : ENUMS.values()) {
			result.put(desc.typeKey, desc.names);
		}
		return Collections.unmodifiableMap(result);
	}

	public static int structCount () {
		return STRUCT_FIELDS.size();
	}

	public static int enumCount () {
		return ENUMS.size();
	}

	public static boolean usesNewUnityModule (final String type) {
		return type != null && type.contains(NEW_TYPE_MODULE);
	}

	/**
	 * Rewrites {@code UnityEngine.CoreModule} assembly qualifiers to legacy
	 * {@code UnityEngine} qualifiers so Windows Store / Xbox saves can be read
	 * by older Steam and GOG builds. Results are memoized per type descriptor.
	 */
	public static String getBackwardsCompatibleType (final String type) {
		if (type == null || !usesNewUnityModule(type)) {
			return type;
		}

		return COMPATIBLE_TYPE_CACHE.computeIfAbsent(
			type, t -> NEW_MODULE_PATTERN.matcher(t).replaceFirst(MODULE_PREFIX + OLD_TYPE_MODULE));
	}
}
