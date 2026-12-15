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

package uk.me.mantas.eternity.save;

import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.save.ComparisonModel.Group;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.SaveDiff.Change;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * Builds the Areas (with streaming chunked file comparison and bounded
 * concurrency) and Everything Else fallback sections for {@link SaveComparison}.
 */
final class ComparisonAreaSection {
	private static final Logger logger = Logger.getLogger(ComparisonAreaSection.class);

	/** Rows "Everything else" lists before it only counts the rest. */
	private static final int MOST_OTHER_ROWS = 400;

	private static final String AREA = ".lvl";
	private static final String MAP = ".fog";
	private static final int CHUNK_BYTES = 64 * 1024;
	private static final int MAX_WORKERS = 4;

	private ComparisonAreaSection () {}

	// ----------------------------------------------------------------- areas

	static Section areaSection (final ComparisonContext ctx) {
		final Section section = new Section("areas", "Areas");
		final Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		all.addAll(filesIn(ctx.first.directory));
		all.addAll(filesIn(ctx.second.directory));
		final List<String> names = new ArrayList<>(all);

		final Map<String, Boolean> same = mapBounded(names, name ->
			sameFile(new File(ctx.first.directory, name), new File(ctx.second.directory, name)));

		final List<String> changed = new ArrayList<>();
		for (final String name : names) {
			if (name.endsWith(AREA) && !same.get(name)
				&& new File(ctx.first.directory, name).isFile()
				&& new File(ctx.second.directory, name).isFile()) {

				changed.add(name);
			}
		}

		final Map<String, List<Row>> stores = mapBounded(changed, name ->
			stores(new File(ctx.first.directory, name), new File(ctx.second.directory, name)));

		for (final String name : names) {
			if (same.get(name)) {
				continue;
			}

			if (name.endsWith(MAP)) {
				ctx.maps++;
				continue;
			}

			final String area = VendorStock.areaName(name.substring(0, name.length() - AREA.length()));
			if (!new File(ctx.first.directory, name).isFile()) {
				section.group("First visited", null).rows.add(new Row(area, null, "visited"));
			} else if (!new File(ctx.second.directory, name).isFile()) {
				section.group("No longer in the save", null).rows.add(new Row(area, "visited", null));
			} else {
				section.group("Changed", null).rows.add(new Row(area, null, null).note("changed"));
				final List<Row> storeRows = stores.get(name);
				if (storeRows != null && !storeRows.isEmpty()) {
					section.group("Stores", null).rows.addAll(storeRows);
				}
			}
		}

		return section;
	}

	/**
	 * Runs independent I/O comparisons across a bounded local thread pool (at
	 * most {@link #MAX_WORKERS} threads) instead of touching the JVM's common
	 * ForkJoinPool or reading whole files into heap concurrently.
	 */
	private static <K, V> Map<K, V> mapBounded (final List<K> keys, final Function<K, V> work) {
		final Map<K, V> results = new LinkedHashMap<>(keys.size());
		if (keys.size() <= 1) {
			for (final K key : keys) {
				results.put(key, work.apply(key));
			}
			return results;
		}

		final int threads = Math.min(MAX_WORKERS, Math.min(keys.size(),
			Math.max(1, Runtime.getRuntime().availableProcessors())));
		final ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
			final Thread t = new Thread(r, "EK-area-compare");
			t.setDaemon(true);
			return t;
		});

		try {
			final List<Callable<V>> tasks = new ArrayList<>(keys.size());
			for (final K key : keys) {
				tasks.add(() -> work.apply(key));
			}

			final List<Future<V>> futures = pool.invokeAll(tasks);
			for (int i = 0; i < keys.size(); i++) {
				results.put(keys.get(i), futures.get(i).get());
			}
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			for (final K key : keys) {
				results.computeIfAbsent(key, work);
			}
		} catch (final ExecutionException e) {
			throw new RuntimeException(e.getCause());
		} finally {
			pool.shutdownNow();
		}

		return results;
	}

	private static List<String> filesIn (final File directory) {
		final String[] names = directory.list((dir, name) ->
			(name.endsWith(AREA) || name.endsWith(MAP)) && new File(dir, name).isFile());

		return names == null ? Collections.emptyList() : Arrays.asList(names);
	}

	/**
	 * Compares two files in streaming 64 KB chunks without loading either file
	 * whole into memory, short-circuiting on length mismatch or first differing byte.
	 */
	static boolean sameFile (final File a, final File b) {
		if (!a.isFile() || !b.isFile()) {
			return a.isFile() == b.isFile();
		}

		if (a.length() != b.length()) {
			return false;
		}

		final byte[] bufA = new byte[CHUNK_BYTES];
		final byte[] bufB = new byte[CHUNK_BYTES];
		try (InputStream inA = Files.newInputStream(a.toPath());
			 InputStream inB = Files.newInputStream(b.toPath())) {

			while (true) {
				final int readA = readChunk(inA, bufA);
				final int readB = readChunk(inB, bufB);
				if (readA != readB) {
					return false;
				}
				if (readA == 0) {
					return true;
				}
				for (int i = 0; i < readA; i++) {
					if (bufA[i] != bufB[i]) {
						return false;
					}
				}
			}
		} catch (final IOException e) {
			logger.error("Unable to compare %s: %s%n", a.getName(), e.getMessage());
			return false;
		}
	}

	private static int readChunk (final InputStream in, final byte[] buf) throws IOException {
		int total = 0;
		while (total < buf.length) {
			final int n = in.read(buf, total, buf.length - total);
			if (n < 0) {
				break;
			}
			total += n;
		}
		return total;
	}

	private static List<Row> stores (final File before, final File after) {
		final List<Row> rows = new ArrayList<>();
		if (!VendorStock.mayHoldStore(before) && !VendorStock.mayHoldStore(after)) {
			return rows;
		}

		final Map<String, VendorStock.Vendor> first = vendors(before);
		final Map<String, VendorStock.Vendor> second = vendors(after);
		final Set<String> ids = new LinkedHashSet<>(first.keySet());
		ids.addAll(second.keySet());

		for (final String id : ids) {
			final VendorStock.Vendor was = first.get(id);
			final VendorStock.Vendor is = second.get(id);
			final Integer countBefore = was == null ? null : was.items.size();
			final Integer countAfter = is == null ? null : is.items.size();
			if (Objects.equals(countBefore, countAfter)) {
				continue;
			}

			final VendorStock.Vendor vendor = is != null ? is : was;
			rows.add(new Row(vendor.name + (vendor.area.isEmpty() ? "" : ", " + vendor.area)
				, countBefore, countAfter).format("items"));
		}

		return rows;
	}

	private static Map<String, VendorStock.Vendor> vendors (final File file) {
		final Map<String, VendorStock.Vendor> vendors = new LinkedHashMap<>();
		VendorStock.readWhole(file).ifPresent(packets -> {
			for (final VendorStock.Vendor vendor : VendorStock.vendorsIn(file.getName(), packets.getPackets())) {
				vendors.put(vendor.id.toLowerCase(Locale.ROOT), vendor);
			}
		});

		return vendors;
	}

	// ---------------------------------------------------------- everything else

	static Section otherSection (final ComparisonContext ctx) {
		final Section section = new Section("other", "Everything else");
		int listed = 0;
		int more = 0;

		for (final Map.Entry<String, List<Change>> object : ctx.changesByObject.entrySet()) {
			final List<Change> changes = ctx.open(object.getKey(), c -> true);
			if (changes.isEmpty()) {
				continue;
			}

			final Group group = section.group(ctx.objectTitle(object.getKey()), ctx.areaOf(object.getKey()));
			for (final Change change : changes) {
				ctx.claim(change);
				if (listed >= MOST_OTHER_ROWS) {
					more++;
					continue;
				}

				final List<Row> rows = ComparisonFormatter.rows(
					change.component.isEmpty() ? change.variable : change.component + " · " + change.variable
					, change, null);
				group.rows.addAll(rows);
				listed += rows.size();
			}
		}

		for (final String id : ctx.diff.removed) {
			if (ctx.claimObject(id)) {
				if (listed++ < MOST_OTHER_ROWS) {
					section.group("No longer in the save", null).rows.add(
						new Row(ctx.objectTitle(id), ctx.areaOf(id), null));
				} else {
					more++;
				}
			}
		}

		for (final String id : ctx.diff.added) {
			if (ctx.claimObject(id)) {
				if (listed++ < MOST_OTHER_ROWS) {
					section.group("New in the save", null).rows.add(
						new Row(ctx.objectTitle(id), null, ctx.areaOf(id)));
				} else {
					more++;
				}
			}
		}

		if (more > 0) {
			section.group("And more", null).rows.add(new Row(String.format(
				"%,d more difference%s", more, more == 1 ? "" : "s"), null, null)
				.note("not listed, to keep this readable"));
		}

		return section;
	}
}
