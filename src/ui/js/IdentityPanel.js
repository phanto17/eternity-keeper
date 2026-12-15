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

// Race, subrace, culture, class, background, gender, deity, paladin order,
// choice adjustments, and live character-sheet totals.
var IdentityPanel = (function () {
	var PLAYABLE_RACES = ['Human', 'Elf', 'Dwarf', 'Godlike', 'Orlan', 'Aumaua'];
	var PLAYABLE_CLASSES = [
		'Fighter', 'Rogue', 'Priest', 'Wizard', 'Barbarian', 'Ranger'
		, 'Druid', 'Paladin', 'Monk', 'Cipher', 'Chanter'];

	var SUBRACES_BY_RACE = {
		Human: ['Meadow_Human', 'Ocean_Human', 'Savannah_Human']
		, Elf: ['Wood_Elf', 'Snow_Elf']
		, Dwarf: ['Mountain_Dwarf', 'Boreal_Dwarf']
		, Godlike: ['Death_Godlike', 'Fire_Godlike', 'Nature_Godlike'
			, 'Moon_Godlike', 'Avian_Godlike']
		, Orlan: ['Hearth_Orlan', 'Wild_Orlan']
		, Aumaua: ['Coastal_Aumaua', 'Island_Aumaua']
	};

	var IDENTITY = [
		{stat: 'CharacterRace', label: 'Race', only: PLAYABLE_RACES}
		, {stat: 'CharacterSubrace', label: 'Subrace'}
		, {stat: 'CharacterClass', label: 'Class', only: PLAYABLE_CLASSES}
		, {stat: 'CharacterCulture', label: 'Culture'}
		, {stat: 'CharacterBackground', label: 'Background'}
		, {stat: 'Gender', label: 'Gender'}
		, {stat: 'Deity', label: 'Deity', whenClass: 'Priest'}
		, {stat: 'PaladinOrder', label: 'Order', whenClass: 'Paladin'}
	];

	var SHEET_ATTRIBUTES = [
		{name: 'Might', stat: 'BaseMight', bonus: 'MightBonus'}
		, {name: 'Constitution', stat: 'BaseConstitution', bonus: 'ConstitutionBonus'}
		, {name: 'Dexterity', stat: 'BaseDexterity', bonus: 'DexterityBonus'}
		, {name: 'Perception', stat: 'BasePerception', bonus: 'PerceptionBonus'}
		, {name: 'Intellect', stat: 'BaseIntellect', bonus: 'IntellectBonus'}
		, {name: 'Resolve', stat: 'BaseResolve', bonus: 'ResolveBonus'}
	];

	var MINUS = '−';
	var identityEffects = null;
	var identityEffectsRequested = false;
	var currentHtml = null;
	var currentSaveData = null;
	var currentCharacter = null;

	var isRealOption = value =>
		value !== 'Count' && value !== 'Undefined' && value.indexOf('DO_NOT_USE') < 0;

	var statValue = (data, stat) =>
		data.stats[stat] === undefined ? '' : String(data.stats[stat].value);

	var humanise = value => String(value)
		.replace(/_/g, ' ')
		.replace(/([a-z])([A-Z])/g, '$1 $2')
		.replace(/\s+/g, ' ')
		.trim();

	var signed = value => (value > 0 ? '+' : MINUS) + Math.abs(value);

	var numberFrom = (data, stat) => {
		var held = data.stats[stat];
		var value = held === undefined ? 0 : parseInt(held.value, 10);
		return isNaN(value) ? 0 : value;
	};

	var adjustmentText = (table, order) => {
		if (!table) {
			return '';
		}

		return order
			.filter(name => table[name])
			.map(name => signed(table[name]) + ' ' + name)
			.join(', ');
	};

	var attributeOrder = () => SHEET_ATTRIBUTES.map(a => a.name);
	var skillOrder = () => GameRules.SKILLS.map(s => s.label);

	var adjustmentsOf = (group, value, field) => {
		var block = (identityEffects || {})[group] || {};
		return (block[value] || {})[field] || null;
	};

	var equippedIn = (saveData, data, slot) => {
		var inventory = (saveData || {}).inventory || {};
		var found = (inventory.characters || []).filter(c => c.guid === data.GUID);
		if (found.length < 1) {
			return null;
		}

		var slots = (found[0].equipment || {}).slots || [];
		var match = slots.filter(entry => entry.slot === slot);
		var item = match.length > 0 ? match[0].item : null;
		return item && item.displayName ? item.displayName : null;
	};

	var ownsAbility = (saveData, data, key) => {
		var owners = ((saveData || {}).abilities || {}).characters || [];
		var mine = owners.filter(owner => owner.guid === data.GUID);
		if (mine.length < 1) {
			return true;
		}

		return (mine[0].abilities || []).some(ability => ability.key === key);
	};

	var optionsFor = (entry, data) => {
		var type = data.stats[entry.stat] ? data.stats[entry.stat].type : '';
		var all = (Eternity.structures && Eternity.structures[type]) || [];

		if (entry.stat === 'CharacterSubrace') {
			var race = statValue(data, 'CharacterRace');
			return SUBRACES_BY_RACE[race] || all.filter(isRealOption);
		}

		if (entry.only) {
			return entry.only.filter(value => all.indexOf(value) > -1);
		}

		return all.filter(isRealOption);
	};

	var identityWarnings = (saveData, data) => {
		var warnings = [];

		if (statValue(data, 'CharacterClass') !== 'Wizard') {
			var grimoire = equippedIn(saveData, data, 'Grimoire');
			if (grimoire) {
				warnings.push('A non-wizard has no grimoire slot, so ' + grimoire
					+ ' can no longer be reached. Unequip it in the Inventory tab.');
			}
		}

		if (statValue(data, 'CharacterRace') === 'Godlike') {
			var head = equippedIn(saveData, data, 'Head');
			if (head) {
				warnings.push('Godlike have no head slot, so ' + head
					+ ' can no longer be reached. Unequip it in the Inventory tab.');
			}
		}

		return warnings;
	};

	var loadIdentityEffects = () => {
		if (identityEffectsRequested || !window.getIdentityEffects) {
			return;
		}

		identityEffectsRequested = true;
		Rpc.call('getIdentityEffects', {}, {
			onSuccess: response => {
				identityEffects = response;
				if (currentHtml && currentCharacter) {
					render(currentHtml, currentSaveData, currentCharacter);
				}
			}
			, onFailure: () => {
				identityEffects = null;
			}
		});
	};

	var abilityEffect = (saveData, data, value) => {
		var ability = ((identityEffects || {}).subrace || {})[value];
		if (!ability) {
			return null;
		}

		var line = $('<div>').addClass('identity-effect identity-ability');
		if (ability.icon) {
			line.append($('<img>')
				.addClass('identity-ability-icon')
				.attr('src', 'data:image/png;base64,' + ability.icon));
		}

		line.append($('<span>').addClass('identity-ability-name').text(ability.name));

		if (ability.description) {
			line.append($('<span>').addClass('identity-ability-desc').text(ability.description));
		}

		if (!ownsAbility(saveData, data, ability.key)) {
			line.append($('<span>')
				.addClass('identity-ability-missing')
				.text('This character does not have it — the game only grants a '
					+ 'racial ability at creation. Add it in the Abilities tab.'));
		}

		return line;
	};

	var devotionEffect = (group, value) => {
		var devotion = ((identityEffects || {})[group] || {})[value];
		if (!devotion) {
			return null;
		}

		var line = $('<div>').addClass('identity-effect');
		if (devotion.positive.length < 1 && devotion.negative.length < 1) {
			return line.text('No dispositions of its own.');
		}

		var ladder = ((identityEffects || {}).dispositionBonus || {}).positive || [];
		var most = ladder.length > 0 ? Math.round(ladder[ladder.length - 1] * 100) : 0;

		line.append($('<span>').addClass('identity-favour')
			.text('Favours ' + devotion.positive.join(', ')));
		line.append($('<span>').addClass('identity-disfavour')
			.text('Disfavours ' + devotion.negative.join(', ')));

		if (most > 0) {
			line.append($('<span>').addClass('identity-effect-note')
				.text('Each matching disposition rank shifts ability power by '
					+ 'up to ' + most + '%, and only for the player character.'));
		}

		return line;
	};

	var effectFor = (saveData, entry, data) => {
		if (!identityEffects) {
			return null;
		}

		var value = statValue(data, entry.stat);
		if (entry.stat === 'CharacterRace' || entry.stat === 'CharacterCulture') {
			var attributes = adjustmentsOf(
				entry.stat === 'CharacterRace' ? 'race' : 'culture', value, 'attributes');
			if (!attributes) {
				return null;
			}

			var text = adjustmentText(attributes, attributeOrder());
			return $('<div>').addClass('identity-effect')
				.text(text === '' ? 'No attribute adjustment.' : text);
		}

		if (entry.stat === 'CharacterClass' || entry.stat === 'CharacterBackground') {
			var skills = adjustmentsOf(
				entry.stat === 'CharacterClass' ? 'characterClass' : 'background', value, 'skills');
			if (!skills) {
				return null;
			}

			var skillText = adjustmentText(skills, skillOrder());
			return $('<div>').addClass('identity-effect')
				.text(skillText === '' ? 'No skill adjustment.' : skillText);
		}

		if (entry.stat === 'CharacterSubrace') {
			return abilityEffect(saveData, data, value);
		}

		if (entry.stat === 'Deity') {
			return devotionEffect('deity', value);
		}

		if (entry.stat === 'PaladinOrder') {
			return devotionEffect('order', value);
		}

		if (entry.stat === 'Gender') {
			return $('<div>').addClass('identity-effect')
				.text('Names and pronouns in text. Nothing on the sheet.');
		}

		return null;
	};

	var chip = (name, total, parts) => $('<div>')
		.addClass('identity-chip')
		.append($('<span>').addClass('identity-chip-name').text(name))
		.append($('<span>').addClass('identity-chip-total').text(total))
		.append($('<span>').addClass('identity-chip-parts').text(parts.join(' ')));

	var renderSheet = (html, data) => {
		var sheet = html.identitySheet.empty();
		if (!identityEffects || !data || !data.stats) {
			return;
		}

		var fromRace = adjustmentsOf('race', statValue(data, 'CharacterRace'), 'attributes') || {};
		var fromCulture = adjustmentsOf('culture', statValue(data, 'CharacterCulture'), 'attributes') || {};
		var fromClass = adjustmentsOf('characterClass', statValue(data, 'CharacterClass'), 'skills') || {};
		var fromBackground = adjustmentsOf('background', statValue(data, 'CharacterBackground'), 'skills') || {};

		var attributeRow = $('<div>').addClass('identity-sheet-row');
		var haveAttributes = false;
		SHEET_ATTRIBUTES.forEach(attribute => {
			if (data.stats[attribute.stat] === undefined) {
				return;
			}

			haveAttributes = true;
			var base = numberFrom(data, attribute.stat);
			var bonus = numberFrom(data, attribute.bonus);
			var race = fromRace[attribute.name] || 0;
			var culture = fromCulture[attribute.name] || 0;
			var total = Math.max(1, base + bonus + race + culture);
			var parts = [base + ' base'];
			if (race) parts.push(signed(race) + ' race');
			if (culture) parts.push(signed(culture) + ' culture');
			if (bonus) parts.push(signed(bonus) + ' bonus');

			attributeRow.append(chip(attribute.name, total, parts));
		});

		var skillRow = $('<div>').addClass('identity-sheet-row');
		var haveSkills = false;
		GameRules.SKILLS.forEach(skill => {
			if (data.stats[skill.stat] === undefined) {
				return;
			}

			haveSkills = true;
			var rank = GameRules.rankForPoints(numberFrom(data, skill.stat));
			var bonus = numberFrom(data, skill.label + 'Bonus');
			var fromTheClass = fromClass[skill.label] || 0;
			var fromTheBackground = fromBackground[skill.label] || 0;
			var total = rank + bonus + fromTheClass + fromTheBackground;
			var parts = ['rank ' + rank];
			if (fromTheClass) parts.push(signed(fromTheClass) + ' class');
			if (fromTheBackground) parts.push(signed(fromTheBackground) + ' background');
			if (bonus) parts.push(signed(bonus) + ' bonus');

			skillRow.append(chip(skill.label, total, parts));
		});

		if (!haveAttributes && !haveSkills) {
			return;
		}

		sheet.append($('<div>').addClass('identity-sheet-head').text('On the character sheet'));
		if (haveAttributes) sheet.append(attributeRow);
		if (haveSkills) sheet.append(skillRow);
	};

	var render = (html, saveData, data) => {
		var grid = html.identityGrid.empty();
		var note = html.identityNote.empty();
		currentHtml = html;
		currentSaveData = saveData;
		currentCharacter = data;

		if (data.resurrectable || !data.stats || data.stats.CharacterRace === undefined) {
			html.identitySheet.empty();
			html.identityPanel.hide();
			return;
		}

		html.identityPanel.show();
		loadIdentityEffects();
		var characterClass = statValue(data, 'CharacterClass');

		IDENTITY.forEach(entry => {
			if (entry.whenClass && entry.whenClass !== characterClass) {
				return;
			}

			var current = data.stats[entry.stat];
			if (current === undefined) {
				return;
			}

			var options = optionsFor(entry, data);
			var select = $('<select>')
				.addClass('form-control identity-select')
				.attr('data-stat', entry.stat)
				.append(options.map(value => $('<option>')
					.prop('selected', value === String(current.value))
					.text(humanise(value))
					.val(value)));

			if (options.indexOf(String(current.value)) < 0) {
				select.prepend($('<option>')
					.prop('selected', true)
					.text(humanise(current.value) + ' (unusual)')
					.val(String(current.value)));
			}

			select.on('change', () => {
				current.value = select.val();
				if (entry.stat === 'CharacterRace') {
					var valid = SUBRACES_BY_RACE[select.val()] || [];
					var subrace = data.stats.CharacterSubrace;
					if (subrace && valid.length > 0 && valid.indexOf(String(subrace.value)) < 0) {
						subrace.value = valid[0];
					}
				}

				Eternity.Modifications.transition({modifications: true});
				render(html, saveData, data);
			});

			var field = $('<div>')
				.addClass('identity-field')
				.append($('<label>').text(entry.label))
				.append(select);

			var effect = effectFor(saveData, entry, data);
			if (effect) {
				field.append(effect);
			}

			grid.append(field);
		});

		renderSheet(html, data);

		identityWarnings(saveData, data).forEach(text =>
			note.append($('<div>').addClass('identity-warning').text(text)));

		note.append($('<div>')
			.addClass('identity-hint')
			.text('Changing class leaves the old class’s abilities in place — '
				+ 'the game rebuilds them from what the save holds rather than '
				+ 'from the class. Use the Abilities tab to sort those out.'));
	};

	var refreshSheet = () => {
		if (currentHtml && currentCharacter) {
			renderSheet(currentHtml, currentCharacter);
		}
	};

	return {
		render: render
		, refreshSheet: refreshSheet
	};
})();
