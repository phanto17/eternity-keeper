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

// We host our own implementation of SharpSerializer which is used in
// Pillars of Eternity to serialize game objects into saves.

import com.google.common.io.LittleEndianDataInputStream;
import com.google.common.io.LittleEndianDataOutputStream;
import org.apache.commons.io.input.CountingInputStream;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.serializer.properties.*;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/**
 * Stateful Polenter SharpSerializer reader/writer over a packet stream file
 * (such as {@code MobileObjects.save} or an {@code .lvl} area file).
 *
 * <p>Reads directly into the {@link Property} tree without materializing
 * reflective mirror POJOs for complex objects, collections, dictionaries, or
 * arrays; {@link SimpleProperty} nodes carry their decoded scalar in both
 * {@code value} and {@code obj}. Loads the target file bytes into memory once
 * on the first {@link #deserialize()} call rather than reopening the file for
 * each of the ~7,000 packets in a save file.
 */
public class SharpSerializer {
	private static final Logger logger = Logger.getLogger(SharpSerializer.class);

	/** Seam allowing serializer unit tests to substitute a mock {@link SharpSerializer}. */
	@FunctionalInterface
	public interface Factory {
		SharpSerializer open (String filename) throws FileNotFoundException;
	}

	private static volatile Factory defaultFactory = SharpSerializer::new;

	public static SharpSerializer open (final String filename) throws FileNotFoundException {
		return defaultFactory.open(filename);
	}

	public static void setDefaultFactory (final Factory factory) {
		defaultFactory = factory == null ? SharpSerializer::new : factory;
	}

	public static void resetDefaultFactory () {
		defaultFactory = SharpSerializer::new;
	}

	public static final Map<String, Class> typeMap = TypeMap.map;

	public static class Elements {
		public static final byte Collection = 1;
		public static final byte ComplexObject = 2;
		public static final byte Dictionary = 3;
		public static final byte MultiArray = 4;
		public static final byte Null = 5;
		public static final byte SimpleObject = 6;
		public static final byte SingleArray = 7;
		public static final byte ComplexObjectWithID = 8;
		public static final byte Reference = 9;
		public static final byte CollectionWithID = 10;
		public static final byte DictionaryWithID = 11;
		public static final byte SingleArrayWithID = 12;
		public static final byte MultiArrayWithID = 13;

		public static boolean isElementWithID (final byte elementID) {
			return elementID == ComplexObjectWithID
				|| elementID == CollectionWithID
				|| elementID == DictionaryWithID
				|| elementID == SingleArrayWithID
				|| elementID == MultiArrayWithID;
		}
	}

	private final File targetFile;
	private long position = 0;
	private byte[] fileBytes = null;

	private SerializerFormat format = SerializerFormat.PRESERVE;

	public SharpSerializer (final String filePath) throws FileNotFoundException {
		targetFile = new File(filePath);
		if (!targetFile.exists()) {
			throw new FileNotFoundException();
		}
	}

	public SharpSerializer toFormat (final SerializerFormat format) {
		this.format = format;
		return this;
	}

	/**
	 * How far into the file the reads have got. A read that fails leaves it
	 * where it was, so the next one starts at the same byte.
	 */
	public long position () {
		return position;
	}

	private byte[] ensureFileBytes () throws IOException {
		if (fileBytes == null) {
			fileBytes = Files.readAllBytes(targetFile.toPath());
		}

		return fileBytes;
	}

	public Optional<Property> deserialize () {
		try {
			final byte[] bytes = ensureFileBytes();
			if (position < 0 || position > bytes.length) {
				return Optional.empty();
			}

			final int offset = (int) position;
			final int remaining = bytes.length - offset;

			try (CountingInputStream counting =
					new CountingInputStream(new ByteArrayInputStream(bytes, offset, remaining));
				LittleEndianDataInputStream stream =
					new LittleEndianDataInputStream(counting)) {

				final Deserializer deserializer =
					new Deserializer(stream, this, remaining);
				final Property property = deserializer.deserialize();
				position += counting.getByteCount();

				return Optional.ofNullable(validateRoot(property));
			}
		} catch (final IOException e) {
			logger.error(
				"Error opening target file '%s' for deserializing: %s%n"
				, targetFile
				, e.getMessage());
		}

		return Optional.empty();
	}

	public void serialize (final Property property) {
		fileBytes = null;
		try {
			final FileOutputStream baseStream = new FileOutputStream(targetFile, true);

			// Unbuffered, every written byte was a syscall — buffering makes
			// writing real saves ~30x faster with byte-identical output.
			try (LittleEndianDataOutputStream stream =
				new LittleEndianDataOutputStream(new BufferedOutputStream(baseStream))) {

				baseStream.getChannel()
					.position(baseStream.getChannel().size());

				final Serializer serializer = new Serializer(stream).toFormat(format);
				serializer.serialize(property);
			}
		} catch (final IOException e) {
			logger.error(
				"Error opening target file '%s' for serializing: %s%n"
				, targetFile
				, e.getMessage());
		}
	}

	// Writes a whole packet stream in one session. Each property still gets
	// its own Serializer so the output is byte-identical to repeated
	// serialize() calls, but the file is opened only once, which makes
	// writing large saves orders of magnitude faster.
	//
	// It appends (invariant 13): callers writing over an existing save use
	// DeserializedPackets.replace, which gives this an empty sibling to write.
	// A failure is thrown rather than logged -- it used to be swallowed here,
	// and every manager then reported success over a truncated file.
	public void serializeAll (final Property count, final List<Property> properties)
		throws IOException {

		fileBytes = null;
		final FileOutputStream baseStream = new FileOutputStream(targetFile, true);

		try (LittleEndianDataOutputStream stream =
			new LittleEndianDataOutputStream(new BufferedOutputStream(baseStream, 65536))) {

			baseStream.getChannel()
				.position(baseStream.getChannel().size());

			new Serializer(stream).toFormat(format).serialize(count);
			for (final Property property : properties) {
				new Serializer(stream).toFormat(format).serialize(property);
			}
		} catch (final IOException e) {
			logger.error(
				"Error serializing to '%s': %s%n", targetFile, e.getMessage());

			throw e;
		}
	}

	private Property validateRoot (final Property property) {
		if (property == null) {
			logger.error("Property is null!%n");
			return null;
		}

		if (property instanceof NullProperty) {
			property.obj = null;
			return property;
		}

		if (property.type == null) {
			logger.error("Tried to deserialize a property with no type!%n");
			return null;
		}

		if (property instanceof SimpleProperty) {
			property.obj = ((SimpleProperty) property).value;
			return property;
		}

		if (property instanceof SingleDimensionalArrayProperty
			|| property instanceof DictionaryProperty
			|| property instanceof CollectionProperty
			|| property instanceof ComplexProperty) {

			return property;
		}

		logger.error("Unimplemented property type!%n");
		return null;
	}
}
