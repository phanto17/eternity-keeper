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
import uk.me.mantas.eternity.game.StrongholdUpgrade;
import uk.me.mantas.eternity.save.ComparisonModel.Group;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.SaveDiff.Change;
import uk.me.mantas.eternity.save.SaveDiff.Leaf;
import uk.me.mantas.eternity.serializer.properties.CollectionProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Builds the Save metadata, Stronghold, and Global Variables sections for
 * {@link SaveComparison}.
 */
final class ComparisonWorldSection {
	private static final Map<String, String> INFO_LABELS = new LinkedHashMap<>();
	static {
		INFO_LABELS.put("SceneTitle", "Area");
		INFO_LABELS.put("Chapter", "Chapter");
		INFO_LABELS.put("UserSaveName", "Name in the load list");
		INFO_LABELS.put("PlayerName", "Main character's name");
		INFO_LABELS.put("RealtimePlayDurationSeconds", "Time played");
		INFO_LABELS.put("RealTimestamp", "Saved");
		INFO_LABELS.put("GameComplete", "Game finished");
		INFO_LABELS.put("ActivePackages", "Expansions");
	}

	private static final Map<String, String> SAVE_LABELS = new HashMap<>();
	static {
		SAVE_LABELS.put("GameState.Difficulty", "Difficulty");
		SAVE_LABELS.put("GameState.ExpertMode", "Expert mode");
		SAVE_LABELS.put("GameState.TrialOfIron", "Trial of Iron");
		SAVE_LABELS.put("GameState.TacticalMode", "Turn-based mode");
		SAVE_LABELS.put("GameState.CheatsEnabled", "Cheats used");
		SAVE_LABELS.put("GameState.ActiveScalers", "Difficulty scaling");
		SAVE_LABELS.put("WorldTime.CurrentTime", "Game time");
		SAVE_LABELS.put("WorldTime.TimeSpentTravelling", "Time spent travelling");
		SAVE_LABELS.put("WorldTime.TimeInCombat", "Time in combat");
		SAVE_LABELS.put("PlayerInventory.currencyTotalValue", "Money");
		SAVE_LABELS.put("PlayerInventory.campingSupplies", "Camping supplies");
		SAVE_LABELS.put("AchievementTracker.m_disableAchievements", "Achievements turned off");
	}

	private static final Map<String, String> STRONGHOLD_LABELS = new HashMap<>();
	static {
		STRONGHOLD_LABELS.put("SerializedIsActivated", "Owned");
		STRONGHOLD_LABELS.put("Prestige", "Prestige");
		STRONGHOLD_LABELS.put("Security", "Security");
		STRONGHOLD_LABELS.put("AvailableTurns", "Turns waiting to be played");
		STRONGHOLD_LABELS.put("m_currentTurn", "Turn");
		STRONGHOLD_LABELS.put("m_Debt", "Debt");
		STRONGHOLD_LABELS.put("BonusTurnMoney", "Bonus money per turn");
		STRONGHOLD_LABELS.put("IsErlTaxActive", "Erl's tax");
		STRONGHOLD_LABELS.put("m_disabled", "Disabled");
		STRONGHOLD_LABELS.put("UnviewedEventCount", "Events not yet seen");
		STRONGHOLD_LABELS.put("m_log", "Log");
		STRONGHOLD_LABELS.put("m_events", "Events");
		STRONGHOLD_LABELS.put("m_adventuresEngaged", "Adventures under way");
		STRONGHOLD_LABELS.put("m_upgradesSpawned", "Upgrades standing");
	}

	private ComparisonWorldSection () {}

	// -------------------------------------------------------------- the save

	static Section saveSection (final ComparisonContext ctx) {
		final Section section = new Section("save", "The save");
		final Group group = section.group("", null);

		for (final Map.Entry<String, String> field : INFO_LABELS.entrySet()) {
			final String before = ctx.first.info.get(field.getKey());
			final String after = ctx.second.info.get(field.getKey());
			if (Objects.equals(before, after)) {
				continue;
			}

			final Row row = new Row(
				field.getValue(), ComparisonFormatter.infoValue(before), ComparisonFormatter.infoValue(after));
			if (field.getKey().equals("RealtimePlayDurationSeconds")) {
				row.format("duration");
			}

			group.rows.add(row);
		}

		final String world = ctx.objectNamed(name -> name.startsWith("Global(Clone)") || name.equals("Global"));
		if (world != null) {
			for (final Change change : ctx.open(world, c ->
				c.component.equals("GameState") || c.component.equals("WorldTime"))) {

				ctx.claim(change);
				if (change.variable.equals("CurrentTime")) {
					group.rows.add(gameTime(ctx, world, change));
					continue;
				}

				group.rows.addAll(ComparisonFormatter.rows(
					saveLabel(change), change, change.component.equals("WorldTime") ? "duration" : null));
			}
		}

		final String player = ctx.people.values().stream().filter(person -> person.player)
			.map(person -> person.id).findFirst().orElse(null);
		if (player != null) {
			for (final String variable : Arrays.asList("currencyTotalValue", "campingSupplies")) {
				ctx.open(player, "PlayerInventory", variable).ifPresent(change -> {
					ctx.claim(change);
					group.rows.addAll(ComparisonFormatter.rows(
						saveLabel(change), change, variable.equals("currencyTotalValue") ? "money" : null));
				});
			}
		}

		final String global = ctx.objectNamed(name -> name.startsWith("InGameGlobal"));
		if (global != null) {
			ctx.open(global, "AchievementTracker", "m_disableAchievements").ifPresent(change -> {
				ctx.claim(change);
				group.rows.addAll(ComparisonFormatter.rows(saveLabel(change), change, null));
			});
		}

		return section;
	}

	private static String saveLabel (final Change change) {
		final String label = SAVE_LABELS.get(change.component + "." + change.variable);
		return label != null ? label : change.component + " · " + ComparisonFormatter.words(change.variable);
	}

	private static Row gameTime (final ComparisonContext ctx, final String world, final Change change) {
		final long start = ComparisonFormatter.seconds(
			ComparisonFormatter.variableOf(ctx.diff.after.get(world), "WorldTime", "AdventureStart"));
		final Object before = ComparisonFormatter.clock(ComparisonFormatter.seconds(change.before), start);
		final Object after = ComparisonFormatter.clock(ComparisonFormatter.seconds(change.after), start);
		final Row row = new Row("Game time", before, after);
		if (change.before != null && change.after != null) {
			final long passed =
				ComparisonFormatter.seconds(change.after) - ComparisonFormatter.seconds(change.before);
			row.change = (passed < 0 ? "−" : "+") + ComparisonFormatter.duration(Math.abs(passed));
		}

		return row;
	}

	// ------------------------------------------------------------ stronghold

	static Section strongholdSection (final ComparisonContext ctx) {
		final Section section = new Section("stronghold", "Stronghold");
		final String global = ctx.objectNamed(name -> name.startsWith("InGameGlobal"));
		if (global == null) {
			return section;
		}

		final Group group = section.group("Caed Nua", null);
		final List<Change> changes = ctx.open(global, "Stronghold");
		changes.sort((a, b) -> Integer.compare(strongholdOrder(a), strongholdOrder(b)));

		for (final Change change : changes) {
			ctx.claim(change);
			switch (change.variable) {
				case "m_upgradesBuilt":
					upgrades(change, group);
					break;

				case "m_hirelingsHired":
					people(
						StrongholdExtractor.hirelingsFromTree(strongholdCollection(ctx, global, true, "m_hirelingsHired"))
						, StrongholdExtractor.hirelingsFromTree(strongholdCollection(ctx, global, false, "m_hirelingsHired"))
						, "on the payroll", group);
					break;

				case "m_prisoners":
					people(
						StrongholdExtractor.prisonersFromTree(strongholdCollection(ctx, global, true, "m_prisoners"))
						, StrongholdExtractor.prisonersFromTree(strongholdCollection(ctx, global, false, "m_prisoners"))
						, "in the dungeon", group);
					break;

				case "SerializedStoredGuids":
					final List<String> prev = ComparisonFormatter.strings(change.before);
					final List<String> next = ComparisonFormatter.strings(change.after);
					for (final String guid : ComparisonFormatter.minus(prev, next)) {
						group.rows.add(new Row(ctx.personName(guid), "waiting at the keep", null));
					}

					for (final String guid : ComparisonFormatter.minus(next, prev)) {
						group.rows.add(new Row(ctx.personName(guid), null, "waiting at the keep"));
					}

					break;

				default:
					final String label = STRONGHOLD_LABELS.get(change.variable);
					group.rows.addAll(ComparisonFormatter.rows(
						label != null ? label : ComparisonFormatter.words(change.variable), change, null));
			}
		}

		return section;
	}

	private static int strongholdOrder (final Change change) {
		switch (change.variable) {
			case "SerializedIsActivated": return 0;
			case "Prestige": return 1;
			case "Security": return 2;
			case "m_upgradesBuilt": return 3;
			case "m_hirelingsHired": return 4;
			case "m_prisoners": return 5;
			case "SerializedStoredGuids": return 6;
			default: return 7;
		}
	}

	private static CollectionProperty strongholdCollection (
		final ComparisonContext ctx, final String id, final boolean before, final String variable) {

		return (before ? ctx.first : ctx.second).model.object(id)
			.flatMap(object -> object.component("Stronghold"))
			.flatMap(stronghold -> stronghold.collection(variable))
			.orElse(null);
	}

	private static void upgrades (final Change change, final Group group) {
		final List<String> before = upgradeNames(change.before);
		final List<String> after = upgradeNames(change.after);
		for (final String name : ComparisonFormatter.minus(before, after)) {
			group.rows.add(new Row(name, "built", null));
		}

		for (final String name : ComparisonFormatter.minus(after, before)) {
			group.rows.add(new Row(name, null, "built"));
		}
	}

	private static List<String> upgradeNames (final Property list) {
		final List<String> names = new ArrayList<>();
		for (final Property item : ComparisonFormatter.items(list)) {
			final Object value = item instanceof SimpleProperty ? ((SimpleProperty) item).value : null;
			if (value instanceof StrongholdUpgrade.Type) {
				final StrongholdUpgrade.Type type = (StrongholdUpgrade.Type) value;
				names.add(StrongholdCatalog.getInstance().lookup(type)
					.map(upgrade -> upgrade.name)
					.filter(name -> !name.isEmpty())
					.orElse(ComparisonFormatter.title(type.name())));
			} else if (value != null) {
				names.add("Upgrade " + value);
			}
		}

		return names;
	}

	private static void people (
		final JSONArray before, final JSONArray after, final String where, final Group group) {

		final Map<String, JSONObject> first = byKey(before);
		final Map<String, JSONObject> second = byKey(after);
		for (final Map.Entry<String, JSONObject> entry : first.entrySet()) {
			if (!second.containsKey(entry.getKey())) {
				group.rows.add(new Row(entry.getValue().optString("name"), where, null));
			}
		}

		for (final Map.Entry<String, JSONObject> entry : second.entrySet()) {
			final JSONObject was = first.get(entry.getKey());
			if (was == null) {
				group.rows.add(new Row(entry.getValue().optString("name"), null, where));
			} else if (was.has("paid") && was.optBoolean("paid") != entry.getValue().optBoolean("paid")) {
				group.rows.add(new Row(entry.getValue().optString("name") + " · paid"
					, was.optBoolean("paid"), entry.getValue().optBoolean("paid")));
			}
		}
	}

	private static Map<String, JSONObject> byKey (final JSONArray list) {
		final Map<String, JSONObject> keyed = new LinkedHashMap<>();
		final Map<String, Integer> seen = new HashMap<>();
		for (int i = 0; i < list.length(); i++) {
			final JSONObject entry = list.getJSONObject(i);
			final String key = entry.optString("key");
			keyed.put(key + "#" + seen.merge(key, 1, Integer::sum), entry);
		}

		return keyed;
	}

	// --------------------------------------------------------------- globals

	static Section globalSection (final ComparisonContext ctx) {
		final Section section = new Section("globals", "Global variables");
		final String global = ctx.objectNamed(name -> name.startsWith("InGameGlobal"));
		if (global == null) {
			return section;
		}

		ctx.open(global, "GlobalVariables", "m_data").ifPresent(change -> {
			ctx.claim(change);
			final Map<String, Row> rows = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			for (final Leaf leaf : SaveDiff.leaves(change.before, change.after)) {
				final String name = leaf.path.startsWith("[") && leaf.path.endsWith("]")
					? leaf.path.substring(1, leaf.path.length() - 1) : leaf.path;
				rows.put(name, new Row(
					name.isEmpty() ? "(unnamed)" : name
					, ComparisonFormatter.value(leaf.before), ComparisonFormatter.value(leaf.after)));
			}

			section.group("", null).rows.addAll(rows.values());
		});

		return section;
	}
}
