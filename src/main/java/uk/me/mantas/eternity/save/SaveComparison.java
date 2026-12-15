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

import org.json.JSONArray;
import org.json.JSONObject;
import uk.me.mantas.eternity.Logger;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.ComparisonModel.Side;

import java.io.File;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Two saves side by side, in the words the rest of the editor uses: a stat
 * under its character, an item by where it went, a global by its name, a
 * quest by its title.
 *
 * <p>{@link SaveDiff} finds every value that differs between the two world
 * states. Each section builder ({@link ComparisonWorldSection},
 * {@link ComparisonInventorySection}, {@link ComparisonJournalSection},
 * {@link ComparisonCharacterSection}, {@link ComparisonAreaSection}) then
 * <em>claims</em> the differences it can explain in {@link ComparisonContext};
 * whatever no section claims is shown under "Everything else", so nothing the
 * files disagree about is hidden.
 *
 * <p>Read-only throughout: both saves are the unpacked copies the save list
 * made.
 */
public final class SaveComparison {
	private static final Logger logger = Logger.getLogger(SaveComparison.class);

	private SaveComparison () {}

	/**
	 * What differs between two unpacked saves, {@code before} first, as the
	 * comparison dialog shows it.
	 */
	public static JSONObject compare (final File before, final File after) {
		final long start = System.currentTimeMillis();

		// Two files of a few megabytes each; they read faster side by side.
		final CompletableFuture<Side> first = CompletableFuture.supplyAsync(() -> Side.read(before));
		final Side second = Side.read(after);
		final Side firstSide = first.join();
		final long read = System.currentTimeMillis();

		final ComparisonContext ctx = new ComparisonContext(firstSide, second);
		ctx.leaveOut();

		// Claimed in specificity order (most specific first, general character
		// changes last) and presented in the player-facing order below.
		final Section save = ComparisonWorldSection.saveSection(ctx);
		final Section grimoires = ComparisonInventorySection.grimoireSection(ctx);
		final Section items = ComparisonInventorySection.itemSection(ctx);
		final Section abilities = ComparisonInventorySection.abilitySection(ctx);
		final Section stronghold = ComparisonWorldSection.strongholdSection(ctx);
		final Section globals = ComparisonWorldSection.globalSection(ctx);
		final Section journal = ComparisonJournalSection.journalSection(ctx);
		final Section characters = ComparisonCharacterSection.characterSection(ctx);
		final long areasFrom = System.currentTimeMillis();
		final Section areas = ComparisonAreaSection.areaSection(ctx);
		final long areaMillis = System.currentTimeMillis() - areasFrom;
		final Section other = ComparisonAreaSection.otherSection(ctx);

		final JSONArray sections = new JSONArray();
		for (final Section section : Arrays.asList(
			save, characters, items, abilities, grimoires, stronghold, globals, journal, areas, other)) {

			if (!section.isEmpty()) {
				sections.put(section.toJSON());
			}
		}

		final JSONArray problems = new JSONArray();
		for (final Side side : Arrays.asList(firstSide, second)) {
			if (side.problem != null) {
				problems.put(side.problem);
			}
		}

		final JSONArray names = new JSONArray();
		ctx.bookkeepingNames.keySet().forEach(names::put);

		final long millis = System.currentTimeMillis() - start;
		final JSONObject counts = new JSONObject()
			.put("differences", ctx.diff.changes.size() + ctx.diff.added.size() + ctx.diff.removed.size())
			.put("shown", ctx.shown)
			.put("leftOut", ctx.leftOut);

		final JSONObject json = new JSONObject()
			.put("before", firstSide.toJSON())
			.put("after", second.toJSON())
			.put("samePlaythrough", Objects.equals(
				firstSide.info.getOrDefault("SessionID", "")
				, second.info.getOrDefault("SessionID", "")))
			.put("sections", sections)
			.put("leftOut", new JSONObject()
				.put("positions", ctx.placesChanged.size())
				.put("bookkeeping", ctx.bookkeeping)
				.put("names", names)
				.put("maps", ctx.maps))
			.put("counts", counts)
			.put("problems", problems)
			.put("icons", ctx.icons)
			.put("millis", millis);

		logger.info("Compared %s with %s in %d ms (%d reading, %d the area files): %s%n"
			, before.getName(), after.getName(), millis, read - start, areaMillis, counts);

		return json;
	}
}
