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

import uk.me.mantas.eternity.save.ComparisonContext.Person;
import uk.me.mantas.eternity.save.ComparisonModel.Group;
import uk.me.mantas.eternity.save.ComparisonModel.Row;
import uk.me.mantas.eternity.save.ComparisonModel.Section;
import uk.me.mantas.eternity.save.SaveDiff.Change;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the Characters section for {@link SaveComparison}, claiming all
 * remaining differences on each character object.
 */
final class ComparisonCharacterSection {
	private static final Map<String, String> CHARACTER_LABELS = new HashMap<>();
	static {
		for (final String attribute : Arrays.asList(
			"Might", "Constitution", "Dexterity", "Perception", "Intellect", "Resolve")) {

			CHARACTER_LABELS.put("CharacterStats.Base" + attribute, attribute);
		}

		for (final String skill : Arrays.asList(
			"Athletics", "Lore", "Mechanics", "Stealth", "Survival", "Crafting")) {

			CHARACTER_LABELS.put("CharacterStats." + skill + "Skill", skill);
		}

		CHARACTER_LABELS.put("CharacterStats.RemainingSkillPoints", "Unspent skill points");
		CHARACTER_LABELS.put("CharacterStats.CharacterClass", "Class");
		CHARACTER_LABELS.put("CharacterStats.CharacterRace", "Race");
		CHARACTER_LABELS.put("CharacterStats.CharacterSubrace", "Subrace");
		CHARACTER_LABELS.put("CharacterStats.CharacterCulture", "Culture");
		CHARACTER_LABELS.put("CharacterStats.CharacterBackground", "Background");
		CHARACTER_LABELS.put("CharacterStats.PaladinOrder", "Paladin order");
		CHARACTER_LABELS.put("CharacterStats.OverrideName", "Name");
		CHARACTER_LABELS.put("CharacterStats.BaseDeflection", "Deflection");
		CHARACTER_LABELS.put("CharacterStats.BaseFortitude", "Fortitude");
		CHARACTER_LABELS.put("CharacterStats.BaseReflexes", "Reflex");
		CHARACTER_LABELS.put("CharacterStats.BaseWill", "Will");
		CHARACTER_LABELS.put("CharacterStats.MaxHealth", "Maximum health");
		CHARACTER_LABELS.put("CharacterStats.MaxStamina", "Maximum endurance");
		CHARACTER_LABELS.put("CharacterStats.m_CurrentFatigueLevel", "Fatigue");
		CHARACTER_LABELS.put("CharacterStats.SerializedStatusEffects", "Effects in play");
		CHARACTER_LABELS.put("Health.CurrentHealth", "Health");
		CHARACTER_LABELS.put("Health.CurrentStamina", "Endurance");
		CHARACTER_LABELS.put("Health.m_needs_current_values", "Refilled on the next load");
		CHARACTER_LABELS.put("PartyMemberStats.TotalDamageDone", "Damage done");
		CHARACTER_LABELS.put("PartyMemberStats.TotalHits", "Hits");
		CHARACTER_LABELS.put("PartyMemberStats.TimesKOed", "Times knocked out");
		CHARACTER_LABELS.put("PartyMemberStats.MaxSingleTargetDamage", "Biggest hit");
		CHARACTER_LABELS.put("PartyMemberStats.TimeInParty", "Time in the party");
		CHARACTER_LABELS.put("PartyMemberAI.IsActiveInParty", "In the party");
		CHARACTER_LABELS.put("PartyMemberAI.AssignedSlot", "Party slot");
		CHARACTER_LABELS.put("Portrait.m_textureLargePath", "Portrait");
		CHARACTER_LABELS.put("Portrait.m_textureSmallPath", "Portrait (party bar)");
		CHARACTER_LABELS.put("Equipment.SelectedWeaponSetSerialized", "Weapon set in hand");
	}

	/** Where a character's values live that need no component named beside them. */
	private static final Set<String> OWN = new HashSet<>(Arrays.asList(
		"CharacterStats", "Health", "PartyMemberStats", "PartyMemberAI", "Portrait"));

	private ComparisonCharacterSection () {}

	static Section characterSection (final ComparisonContext ctx) {
		final Section section = new Section("characters", "Characters");
		for (final Person person : ctx.peopleInOrder()) {
			final Group group = section.group(person.name, person.kind);
			if (ctx.claimObject(person.id)) {
				group.note = person.kind + (ctx.diff.added.contains(person.id)
					? ", new in the save" : ", no longer in the save");
			}

			for (final Change change : ctx.open(person.id, c -> true)) {
				ctx.claim(change);
				final String key = change.component + "." + change.variable;
				final String label = CHARACTER_LABELS.containsKey(key) ? CHARACTER_LABELS.get(key)
					: change.component.isEmpty() ? ComparisonFormatter.words(change.variable)
					: OWN.contains(change.component) ? ComparisonFormatter.words(change.variable)
					: change.component + " · " + ComparisonFormatter.words(change.variable);

				final String format = key.endsWith("Skill") && key.startsWith("CharacterStats.") ? "skill"
					: key.startsWith("PartyMemberStats.Time") ? "duration"
					: null;

				final List<Row> rows = ComparisonFormatter.rows(label, change, format);
				if (change.component.equals("Portrait")) {
					rows.forEach(row -> {
						row.before = ComparisonFormatter.fileName(row.before);
						row.after = ComparisonFormatter.fileName(row.after);
					});
				}

				group.rows.addAll(rows);
			}

			if (group.rows.isEmpty() && !ctx.claimedObjects.contains(person.id)) {
				section.groups.remove(group);
			}
		}

		return section;
	}
}
