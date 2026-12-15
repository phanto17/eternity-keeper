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

import uk.me.mantas.eternity.save.ComparisonModel.Group;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.SaveDiff.Change;
import uk.me.mantas.eternity.save.SaveDiff.Leaf;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the Quests, Conversations, and Reputation section for
 * {@link SaveComparison}, with pre-compiled patterns for disposition/objective
 * paths and quest file names.
 */
final class ComparisonJournalSection {
	private static final String[] AXES = {
		"Benevolent", "Cruel", "Clever", "Stoic", "Aggressive"
		, "Diplomatic", "Passionate", "Rational", "Honest", "Deceptive"};

	private static final Pattern DISPOSITION_PATH = Pattern.compile("^\\.m_dispositions\\[(\\d+)]$");
	private static final Pattern OBJECTIVE_PATH = Pattern.compile("^\\.objectiveTimestamps\\[(\\d+)]");

	private ComparisonJournalSection () {}

	static Section journalSection (final ComparisonContext ctx) {
		final Section section = new Section("journal", "Quests and reputation");
		final String global = ctx.objectNamed(name -> name.startsWith("InGameGlobal"));
		if (global == null) {
			return section;
		}

		final List<Change> quests = ctx.open(global, "QuestManager");
		if (!quests.isEmpty()) {
			final Group group = section.group("Quests", null);
			quests.forEach(ctx::claim);
			group.rows.addAll(questRows(ctx, global));
			if (group.rows.isEmpty()) {
				group.rows.add(new Row("Active quests", null, null)
					.note("changed, in a form the editor does not read"));
			}
		}

		for (final Change change : ctx.open(global, "ConversationManager")) {
			ctx.claim(change);
			section.group("Conversations", null).rows.add(
				change.variable.equals("MarkedAsRead")
					? new Row("Lines read", null, null).note("changed")
					: new Row(ComparisonFormatter.words(change.variable)
						, ComparisonFormatter.value(change.before), ComparisonFormatter.value(change.after)));
		}

		for (final Change change : ctx.open(global, "ReputationManager")) {
			ctx.claim(change);
			final Group group = section.group("Reputation", null);
			if (change.variable.equals("PlayerDisposition")) {
				for (final Leaf leaf : SaveDiff.leaves(change.before, change.after)) {
					final String axis = axis(leaf.path);
					group.rows.add(new Row(axis != null ? "Disposition · " + axis : "Disposition" + leaf.path
						, ComparisonFormatter.value(leaf.before), ComparisonFormatter.value(leaf.after)));
				}
			} else {
				group.rows.addAll(
					ComparisonFormatter.rows(ComparisonFormatter.words(change.variable), change, null));
			}
		}

		return section;
	}

	private static String axis (final String path) {
		final Matcher matcher = DISPOSITION_PATH.matcher(path);
		if (!matcher.matches()) {
			return null;
		}

		final int index = Integer.parseInt(matcher.group(1));
		return index < AXES.length ? AXES[index] : null;
	}

	private static List<Row> questRows (final ComparisonContext ctx, final String global) {
		final Optional<QuestTrackerBlob> trackersBefore = trackers(
			ComparisonFormatter.variableOf(ctx.diff.before.get(global), "QuestManager", "QuestTrackers"));
		final Optional<QuestTrackerBlob> trackersAfter = trackers(
			ComparisonFormatter.variableOf(ctx.diff.after.get(global), "QuestManager", "QuestTrackers"));
		final Map<Object, Property> before = ComparisonFormatter.entries(
			ComparisonFormatter.variableOf(ctx.diff.before.get(global), "QuestManager", "Timestamps"));
		final Map<Object, Property> after = ComparisonFormatter.entries(
			ComparisonFormatter.variableOf(ctx.diff.after.get(global), "QuestManager", "Timestamps"));

		final Set<String> quests = new LinkedHashSet<>();
		before.keySet().forEach(quest -> quests.add(String.valueOf(quest)));
		after.keySet().forEach(quest -> quests.add(String.valueOf(quest)));
		trackersBefore.ifPresent(blob -> quests.addAll(blob.quests()));
		trackersAfter.ifPresent(blob -> quests.addAll(blob.quests()));

		final TreeMap<String, Row> rows = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (final String quest : quests) {
			final Property was = before.get(quest);
			final Property is = after.get(quest);
			final Optional<QuestTrackerBlob.Tracker> trackedBefore =
				trackersBefore.flatMap(blob -> blob.tracker(quest));
			final Optional<QuestTrackerBlob.Tracker> trackedAfter =
				trackersAfter.flatMap(blob -> blob.tracker(quest));
			final boolean metBefore = was != null || trackedBefore.isPresent();
			final boolean metAfter = is != null || trackedAfter.isPresent();
			final String stateBefore = metBefore ? state(trackersBefore, quest) : null;
			final String stateAfter = metAfter ? state(trackersAfter, quest) : null;
			final int firedBefore = trackedBefore.map(QuestTrackerBlob.Tracker::eventsFired).orElse(0);
			final int firedAfter = trackedAfter.map(QuestTrackerBlob.Tracker::eventsFired).orElse(0);

			if (SaveDiff.same(was, is) && Objects.equals(stateBefore, stateAfter) && firedBefore == firedAfter) {
				continue;
			}

			final QuestText text = QuestText.of(quest);
			final Row row = new Row(text.title, stateBefore, stateAfter);
			final List<String> reached = new ArrayList<>();
			if (is != null) {
				for (final Leaf leaf : SaveDiff.leaves(was, is)) {
					final Matcher objective = OBJECTIVE_PATH.matcher(leaf.path);
					if (objective.find() && ComparisonFormatter.seconds(leaf.after) > 0) {
						text.objective(Integer.parseInt(objective.group(1))).ifPresent(reached::add);
					}
				}
			}

			if (!reached.isEmpty()) {
				row.note(String.join(" ", new LinkedHashSet<>(reached)));
			} else if (firedAfter > firedBefore && Objects.equals(stateBefore, stateAfter)) {
				row.note("further on");
			}

			rows.put(text.title + "\u0000" + quest, row);
		}

		return new ArrayList<>(rows.values());
	}

	private static String state (final Optional<QuestTrackerBlob> trackers, final String quest) {
		final Optional<QuestTrackerBlob.Tracker> tracker = trackers.flatMap(blob -> blob.tracker(quest));
		if (!tracker.isPresent()) {
			return "under way";
		}

		return tracker.get().failed() ? "failed" : tracker.get().endState() >= 0 ? "finished" : "under way";
	}

	private static Optional<QuestTrackerBlob> trackers (final Property blob) {
		if (!(blob instanceof SimpleProperty) || !(((SimpleProperty) blob).value instanceof Byte[])) {
			return Optional.empty();
		}

		final Byte[] boxed = (Byte[]) ((SimpleProperty) blob).value;
		final byte[] bytes = new byte[boxed.length];
		for (int i = 0; i < boxed.length; i++) {
			bytes[i] = boxed[i] == null ? 0 : boxed[i];
		}

		return QuestTrackerBlob.parse(bytes);
	}

	/** A quest's title and objectives, as the journal shows them. */
	static final class QuestText {
		private static final Pattern QUEST_EXT = Pattern.compile("(?i)\\.quest$");
		private static final Pattern QUEST_PX = Pattern.compile("(?i)^px\\d+_");
		private static final Pattern QUEST_NUM = Pattern.compile("^\\d+_");
		private static final Pattern QUEST_PREFIX = Pattern.compile("(?i)^(cp|companion)_");
		private static final Pattern QUEST_TYPE = Pattern.compile("(?i)^(qst|tsk)_");

		final String title;
		private final Map<Integer, String> entries;

		private QuestText (final String title, final Map<Integer, String> entries) {
			this.title = title;
			this.entries = entries;
		}

		static QuestText of (final String questFile) {
			final Map<Integer, String> entries = GameText.getInstance().quest(questFile);
			final String title = entries.get(0);
			return new QuestText(title != null && !title.isEmpty() ? title : fromFile(questFile), entries);
		}

		Optional<String> objective (final int id) {
			return id > 0 && id < 10000 ? Optional.ofNullable(entries.get(id)) : Optional.empty();
		}

		private static String fromFile (final String questFile) {
			String name = questFile.replace('\\', '/');
			name = QUEST_EXT.matcher(name.substring(name.lastIndexOf('/') + 1)).replaceFirst("");
			name = QUEST_PX.matcher(name).replaceFirst("");
			name = QUEST_NUM.matcher(name).replaceFirst("");
			name = QUEST_PREFIX.matcher(name).replaceFirst("");
			name = QUEST_TYPE.matcher(name).replaceFirst("");
			final String spaced = name.replace('_', ' ').trim();
			return spaced.isEmpty() ? questFile
				: Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
		}
	}
}
