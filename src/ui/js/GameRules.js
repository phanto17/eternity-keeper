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

// Shared Pillars of Eternity game rules, tables, and display helpers used
// across the editor views and Node unit tests (Chrome 45 compatible).
var GameRules = (function () {
	// The six trainable skills. The save stores cumulative skill POINTS while
	// the game displays a RANK: reaching rank N costs 1+2+...+N = N(N+1)/2
	// points (CharacterStats.GetPointsForSkillLevel / CalculateSkillLevelViaPoints).
	var SKILLS = [
		{stat: 'AthleticsSkill', label: 'Athletics'}
		, {stat: 'StealthSkill', label: 'Stealth'}
		, {stat: 'LoreSkill', label: 'Lore'}
		, {stat: 'MechanicsSkill', label: 'Mechanics'}
		, {stat: 'SurvivalSkill', label: 'Survival'}
		, {stat: 'CraftingSkill', label: 'Crafting'}
	];

	var MAX_SKILL_RANK = 20;

	var pointsForRank = rank => rank * (rank + 1) / 2;

	var rankForPoints = points => {
		var numeric = parseInt(points, 10) || 0;
		if (numeric <= 0) {
			return 0;
		}

		return Math.floor((Math.sqrt(8 * numeric + 1) - 1) / 2);
	};

	// Live stat lookup from CharacterStats rather than the opener's snapshot so
	// unsaved Identity edits (race/class/subrace) take effect immediately.
	var liveStat = (character, key) => {
		if (!character || !character.stats || !character.stats[key]) {
			return '';
		}

		var value = character.stats[key].value;
		return value === null || value === undefined ? '' : String(value);
	};

	/**
	 * Equipment.HasEquipmentSlot's rules for the two slots Identity can change:
	 * Head exists for non-Godlike and Grimoire only for Wizards; Pet belongs to
	 * the Player object and is kept as sent by the server.
	 */
	var unavailableSlotsNow = (character, serverList) => {
		var out = (serverList || []).filter(
			slot => slot !== 'Head' && slot !== 'Grimoire');

		if (liveStat(character, 'CharacterRace') === 'Godlike') {
			out.push('Head');
		}

		if (liveStat(character, 'CharacterClass') !== 'Wizard') {
			out.push('Grimoire');
		}

		return out;
	};

	/** The save's display name: typed save name, else area title, else system name. */
	var saveDisplayName = info => {
		if (!info) {
			return '';
		}

		return info.userSaveName || info.sceneTitle || info.systemName || '';
	};

	// ---- inventory constants & rules ----------------------------------------

	// Paper doll columns as drawn in v3.9.5 (character faces viewer, so
	// RightRing sits on the viewer's left).
	var DOLL_LEFT = ['Head', 'Chest', 'RightRing', 'Feet', 'Pet'];
	var DOLL_RIGHT = ['Neck', 'Hands', 'LeftRing', 'Waist', 'Grimoire'];

	var SLOT_LABELS = {
		Head: 'Head', Neck: 'Neck', Chest: 'Armour', Hands: 'Hands'
		, RightRing: 'Ring', LeftRing: 'Ring', Feet: 'Feet'
		, Waist: 'Waist', Grimoire: 'Grimoire', Pet: 'Pet', Cape: 'Cape'
	};

	var SLOT_TITLES = {
		Head: 'Head', Neck: 'Neck', Chest: 'Armour', Hands: 'Hands'
		, RightRing: 'Right-hand ring', LeftRing: 'Left-hand ring', Feet: 'Feet'
		, Waist: 'Waist', Grimoire: 'Grimoire', Pet: 'Pet', Cape: 'Cape'
	};

	var SLOT_INDEX = {
		Head: 0, Neck: 1, Chest: 2, Hands: 3, RightRing: 4, LeftRing: 5
		, Cape: 6, Feet: 7, Waist: 8, Grimoire: 9, Pet: 10
	};

	var SLOT_FLAG = {
		Head: 'HeadSlot', Neck: 'NeckSlot', Chest: 'ArmorSlot', Hands: 'HandSlot'
		, RightRing: 'RingRightHandSlot', LeftRing: 'RingLeftHandSlot'
		, Feet: 'FeetSlot', Waist: 'WaistSlot', Grimoire: 'GrimoireSlot'
		, Pet: 'PetSlot', Cape: ''
	};

	var SET_NAMES = ['I', 'II', 'III', 'IV'];

	// UIInventoryFilter categories shared by stash, item browser, and vendors.
	var FILTERS = [
		{value: 1, icon: 'fa-crosshairs', label: 'Weapons'}
		, {value: 2, icon: 'fa-shield', label: 'Armour'}
		, {value: 8, icon: 'fa-user', label: 'Clothing'}
		, {value: 16, icon: 'fa-flask', label: 'Consumables'}
		, {value: 32, icon: 'fa-leaf', label: 'Ingredients'}
		, {value: 64, icon: 'fa-star', label: 'Quest items'}
		, {value: 128, icon: 'fa-ellipsis-h', label: 'Miscellaneous'}
	];

	// EconomyManager.ItemModCostMultiplier: cheapest enchantment costs 1000 cp.
	var UNENCHANTED_BELOW = 1000;
	var JUNK_FILTERS = [1, 2, 8]; // WEAPONS, ARMOR, CLOTHING
	var NEVER_JUNK_SLOTS = ['GrimoireSlot', 'PetSlot'];

	var isTwoHanded = item =>
		!!item && (item.slots || []).indexOf('BothPrimaryAndSecondarySlot') >= 0;

	var sellValueOf = item =>
		(item.sellValue || 0) * Math.max(1, item.stackSize || 1);

	var unitsIn = items =>
		(items || []).reduce((sum, item) => sum + Math.max(1, item.stackSize || 1), 0);

	var goesInAProtectedSlot = item =>
		(item.slots || []).some(slot => NEVER_JUNK_SLOTS.indexOf(slot) >= 0);

	var isJunk = item =>
		!!item
		&& !item.quest
		&& (item.sellValue || 0) > 0
		&& (item.value || 0) < UNENCHANTED_BELOW
		&& item.quality !== 'unique'
		&& item.quality !== 'soulbound'
		&& JUNK_FILTERS.indexOf(item.filter || 0) >= 0
		&& !goesInAProtectedSlot(item);

	// "assets/.../ring_hag.prefab" -> "ring_hag"; the packet's ObjectName.
	var prefabNameOf = item => {
		var path = (item && item.baseItem) || '';
		var file = path.substring(path.lastIndexOf('/') + 1);
		return file.replace(/\.prefab$/i, '') || (item && item.key) || '';
	};

	var slotNameOf = index => {
		var keys = Object.keys(SLOT_INDEX);
		for (var i = 0; i < keys.length; i++) {
			if (SLOT_INDEX[keys[i]] === index) {
				return keys[i];
			}
		}

		return undefined;
	};

	return {
		SKILLS: SKILLS
		, MAX_SKILL_RANK: MAX_SKILL_RANK
		, pointsForRank: pointsForRank
		, rankForPoints: rankForPoints
		, liveStat: liveStat
		, unavailableSlotsNow: unavailableSlotsNow
		, saveDisplayName: saveDisplayName
		, DOLL_LEFT: DOLL_LEFT
		, DOLL_RIGHT: DOLL_RIGHT
		, SLOT_LABELS: SLOT_LABELS
		, SLOT_TITLES: SLOT_TITLES
		, SLOT_INDEX: SLOT_INDEX
		, SLOT_FLAG: SLOT_FLAG
		, SET_NAMES: SET_NAMES
		, FILTERS: FILTERS
		, isTwoHanded: isTwoHanded
		, sellValueOf: sellValueOf
		, unitsIn: unitsIn
		, isJunk: isJunk
		, prefabNameOf: prefabNameOf
		, slotNameOf: slotNameOf
	};
})();

if (typeof module !== 'undefined' && module.exports) {
	module.exports = GameRules;
}
