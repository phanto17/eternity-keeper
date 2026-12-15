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

// Pure, DOM-free working copy and rule engine for InventoryEditor.
// Runs identically in Chrome 45 and Node unit tests (src/test/js/InventoryModelTest.js).
var InventoryModel = (function () {
	var rules = (typeof GameRules !== 'undefined') ? GameRules : require('./GameRules.js');

	var STASH = 'StashInventory';
	var EQUIPMENT = 'Equipment';
	var QUICKBAR = 'QuickbarInventory';
	var WEAPONS = 'WeaponSets';

	var shallowCopy = (obj, extra) => {
		var out = {};
		if (obj) {
			Object.keys(obj).forEach(k => { out[k] = obj[k]; });
		}
		if (extra) {
			Object.keys(extra).forEach(k => { out[k] = extra[k]; });
		}
		return out;
	};

	var containerKey = (characterGuid, component) => characterGuid + '|' + component;

	var parseKey = key => {
		var parts = key.split('|');
		return {character: parts[0], component: parts[1]};
	};

	var newGuid = () =>
		'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => {
			var r = Math.random() * 16 | 0;
			return (c === 'x' ? r : (r & 0x3 | 0x8)).toString(16);
		});

	var create = getSaveData => {
		var model = {};
		model.containers = {};
		model.original = {};
		model.equipment = {};
		model.originalEquipment = {};
		model.weapons = {};
		model.originalWeapons = {};
		model.sold = {units: 0, total: 0};
		model.builtFor = '';

		var saveData = () => getSaveData() || {};
		var inventory = () => saveData().inventory || {};

		model.lookupCharacter = guid => {
			var match = (saveData().characters || []).filter(c => c.GUID === guid);
			return match.length > 0 ? match[0] : null;
		};

		model.characterName = guid => {
			var character = model.lookupCharacter(guid);
			return character ? character.name : 'Unknown';
		};

		model.characterPortrait = guid => {
			var character = model.lookupCharacter(guid);
			return character ? character.portrait : '';
		};

		model.characterInfo = guid =>
			(inventory().characters || []).filter(c => c.guid === guid)[0] || null;

		model.liveCharacterClass = guid => {
			var stats = model.lookupCharacter(guid);
			if (stats && stats.stats && stats.stats.CharacterClass && stats.stats.CharacterClass.value) {
				return stats.stats.CharacterClass.value;
			}

			var character = model.characterInfo(guid);
			return character ? character.characterClass : '';
		};

		model.sortedCharacters = () => {
			return (inventory().characters || []).slice().sort((a, b) => {
				if (!!a.isPlayer !== !!b.isPlayer) {
					return a.isPlayer ? -1 : 1;
				}

				return model.characterName(a.guid).localeCompare(model.characterName(b.guid));
			});
		};

		model.weaponSetLimit = guid => {
			var character = model.characterInfo(guid);
			return character && character.maxWeaponSets ? character.maxWeaponSets : 2;
		};

		model.packComponentOf = characterGuid => {
			var character = model.characterInfo(characterGuid);
			return character ? character.packComponent : 'Inventory';
		};

		model.slotAvailable = (characterGuid, slotName) => {
			var character = model.characterInfo(characterGuid);
			if (!character) {
				return false;
			}

			var stats = model.lookupCharacter(characterGuid);
			return rules.unavailableSlotsNow(stats, character.unavailableSlots)
				.indexOf(slotName) < 0;
		};

		model.partyFingerprint = () =>
			(inventory().characters || []).map(c => c.guid).sort().join(',');

		model.hasWorkingCopy = () => Object.keys(model.containers).length > 0;

		model.reset = () => {
			model.containers = {};
			model.original = {};
			model.equipment = {};
			model.originalEquipment = {};
			model.weapons = {};
			model.originalWeapons = {};
			model.sold = {units: 0, total: 0};
			model.builtFor = '';
		};

		model.buildWorkingCopy = () => {
			model.sold = {units: 0, total: 0};
			model.containers = {};
			model.original = {};
			model.equipment = {};
			model.originalEquipment = {};
			model.weapons = {};
			model.originalWeapons = {};
			model.builtFor = model.partyFingerprint();

			var data = inventory();
			(data.characters || []).forEach(character => {
				var key = containerKey(character.guid, character.packComponent);
				model.containers[key] = {
					maxItems: character.pack.maxItems
					, items: character.pack.items.map(item => shallowCopy(item))
				};

				model.containers[key].items.forEach(item => {
					model.original[item.guid] = {
						character: character.guid
						, component: character.packComponent
						, stackSize: item.stackSize
						, uiSlot: item.uiSlot
					};
				});

				var worn = (character.equipment.slots || []).map(
					slot => slot.item ? shallowCopy(slot.item) : null);

				model.equipment[character.guid] = worn;
				model.originalEquipment[character.guid] = worn.map(
					item => item ? item.guid : '');

				worn.forEach((item, index) => {
					if (item) {
						model.original[item.guid] = {
							character: character.guid
							, component: EQUIPMENT
							, equipmentSlot: index
							, stackSize: 1
							, uiSlot: -1
						};
					}
				});

				var sets = [];
				(character.equipment.weaponSets || []).forEach(set => {
					sets[set.index * 2] = set.primary ? shallowCopy(set.primary) : null;
					sets[set.index * 2 + 1] = set.secondary ? shallowCopy(set.secondary) : null;
				});

				for (var w = 0; w < 8; w++) {
					if (sets[w] === undefined) {
						sets[w] = null;
					}
				}

				model.weapons[character.guid] = sets;
				model.originalWeapons[character.guid] = sets.map(item => item ? item.guid : '');
				sets.forEach((item, index) => {
					if (item) {
						model.original[item.guid] = {
							character: character.guid
							, component: EQUIPMENT
							, weaponSlot: index
							, stackSize: 1
							, uiSlot: -1
						};
					}
				});

				var quickKey = containerKey(character.guid, QUICKBAR);
				model.containers[quickKey] = {
					maxItems: (character.quickbar && character.quickbar.maxItems) || 4
					, items: ((character.quickbar && character.quickbar.items) || []).map(
						item => shallowCopy(item))
				};

				model.containers[quickKey].items.forEach(item => {
					model.original[item.guid] = {
						character: character.guid
						, component: QUICKBAR
						, stackSize: item.stackSize
						, uiSlot: item.uiSlot
					};
				});
			});

			var player = (data.characters || []).filter(c => c.isPlayer)[0];
			if (data.stash && player) {
				var stashKey = containerKey(player.guid, STASH);
				model.containers[stashKey] = {
					maxItems: data.stash.maxItems
					, items: data.stash.items.map(item => shallowCopy(item))
				};

				model.containers[stashKey].items.forEach(item => {
					model.original[item.guid] = {
						character: player.guid
						, component: STASH
						, stackSize: item.stackSize
						, uiSlot: item.uiSlot
					};
				});
			}
		};

		// ---- locating & placement ---------------------------------------------

		model.findItem = guid => {
			var keys = Object.keys(model.containers);
			for (var k = 0; k < keys.length; k++) {
				var key = keys[k];
				var items = model.containers[key].items;
				for (var i = 0; i < items.length; i++) {
					if (items[i].guid === guid) {
						return {key: key, item: items[i]};
					}
				}
			}

			var owners = Object.keys(model.equipment);
			for (var o = 0; o < owners.length; o++) {
				var owner = owners[o];
				for (var index = 0; index < model.equipment[owner].length; index++) {
					var worn = model.equipment[owner][index];
					if (worn && worn.guid === guid) {
						return {
							key: containerKey(owner, EQUIPMENT)
							, item: worn
							, equipmentSlot: index
						};
					}
				}
			}

			var wielders = Object.keys(model.weapons);
			for (var j = 0; j < wielders.length; j++) {
				var wielder = wielders[j];
				for (var w = 0; w < model.weapons[wielder].length; w++) {
					var held = model.weapons[wielder][w];
					if (held && held.guid === guid) {
						return {
							key: containerKey(wielder, WEAPONS)
							, item: held
							, weaponSlot: w
						};
					}
				}
			}

			return null;
		};

		model.detach = held => {
			if (held.equipmentSlot !== undefined) {
				model.equipment[parseKey(held.key).character][held.equipmentSlot] = null;
			} else if (held.weaponSlot !== undefined) {
				model.weapons[parseKey(held.key).character][held.weaponSlot] = null;
			} else {
				model.containers[held.key].items =
					model.containers[held.key].items.filter(i => i.guid !== held.item.guid);
			}
		};

		model.firstFreeSlot = container => {
			var taken = {};
			container.items.forEach(i => { taken[i.uiSlot] = true; });
			var slot = 0;
			while (taken[slot]) {
				slot++;
			}
			return slot;
		};

		model.slotOrFirstFree = (container, item, slot) => {
			var occupied = container.items
				.filter(i => i.guid !== item.guid && i.uiSlot === slot).length > 0;
			return (slot >= 0 && !occupied) ? slot : model.firstFreeSlot(container);
		};

		model.stackCapFor = item => {
			var located = model.findItem(item.guid);
			return located && parseKey(located.key).component === STASH
				? Infinity : (item.maxStack || 1);
		};

		model.fullMessage = key => {
			var where = parseKey(key);
			if (where.component === STASH) {
				return 'The stash is full.';
			}

			return model.characterName(where.character)
				+ (where.component === QUICKBAR ? '’s quick slots are full' : '’s pack is full')
				+ ' — free a slot first.';
		};

		// ---- legality checks --------------------------------------------------

		model.soulboundRejection = (characterGuid, item) => {
			if (!item || !item.boundTo
				|| item.boundTo.toLowerCase() === characterGuid.toLowerCase()) {

				return null;
			}

			var owner = (saveData().characters || []).filter(
				c => (c.GUID || '').toLowerCase() === item.boundTo.toLowerCase())[0];

			return item.displayName + ' is soulbound to '
				+ (owner ? owner.name : 'someone else') + '.';
		};

		model.rejection = (characterGuid, slotName, item) => {
			var character = model.characterInfo(characterGuid);
			if (!character) {
				return 'That character has no equipment.';
			}

			if (!model.slotAvailable(characterGuid, slotName)) {
				if (slotName === 'Head') {
					return model.characterName(characterGuid)
						+ ' is Godlike — nothing can be worn on their head.';
				}
				if (slotName === 'Grimoire') {
					return 'Only wizards carry a grimoire.';
				}
				if (slotName === 'Pet') {
					return 'Only the main character can have a pet.';
				}
				return 'That slot does not exist for this character.';
			}

			var bound = model.soulboundRejection(characterGuid, item);
			if (bound) {
				return bound;
			}

			var flag = rules.SLOT_FLAG[slotName];
			if (!item.slots || item.slots.indexOf(flag) < 0) {
				return item.displayName + ' cannot be worn in the '
					+ (rules.SLOT_TITLES[slotName] || slotName).toLowerCase() + ' slot.';
			}

			if (item.classes && item.classes.length > 0
				&& item.classes.indexOf(model.liveCharacterClass(characterGuid)) < 0) {

				return item.displayName + ' can only be used by: ' + item.classes.join(', ') + '.';
			}

			return null;
		};

		model.weaponRejection = (characterGuid, slotIndex, item, partner) => {
			var character = model.characterInfo(characterGuid);
			if (!character) {
				return 'That character has no equipment.';
			}

			var set = Math.floor(slotIndex / 2);
			if (set >= model.weaponSetLimit(characterGuid)) {
				return model.characterName(characterGuid) + ' has not unlocked weapon set '
					+ rules.SET_NAMES[set] + '.';
			}

			var bound = model.soulboundRejection(characterGuid, item);
			if (bound) {
				return bound;
			}

			var offHand = slotIndex % 2 === 1;
			if (item.slots) {
				if (offHand && rules.isTwoHanded(item)) {
					return item.displayName + ' takes both hands, so it only goes in the main hand.';
				}

				var flag = offHand ? 'SecondaryWeaponSlot' : 'PrimaryWeaponSlot';
				if (item.slots.indexOf(flag) < 0) {
					return item.displayName + ' cannot go in the '
						+ (offHand ? 'off-hand' : 'main hand') + '.';
				}
			}

			if (item.classes && item.classes.length > 0
				&& item.classes.indexOf(model.liveCharacterClass(characterGuid)) < 0) {

				return item.displayName + ' can only be used by: ' + item.classes.join(', ') + '.';
			}

			if (partner && (rules.isTwoHanded(item) || rules.isTwoHanded(partner))) {
				return 'Two-handed weapon requires two slots: '
					+ (rules.isTwoHanded(item) ? item : partner).displayName
					+ ' has to be alone in its weapon set.';
			}

			return null;
		};

		model.displacedRejection = (held, displaced, target) => {
			if (!displaced) {
				return null;
			}

			var origin = parseKey(held.key).character;
			if (held.weaponSlot !== undefined) {
				var partnerIndex = held.weaponSlot ^ 1;
				var partner = target.weaponSet && target.character === origin
					&& target.index === partnerIndex
					? held.item
					: model.weapons[origin][partnerIndex];

				return model.weaponRejection(origin, held.weaponSlot, displaced, partner);
			}

			if (held.equipmentSlot !== undefined) {
				return model.rejection(origin, rules.slotNameOf(held.equipmentSlot), displaced);
			}

			return null;
		};

		// ---- mutations --------------------------------------------------------

		var swapInto = (slots, slotIndex, held) => {
			var displaced = slots[slotIndex];
			var origin = held.key;
			var originEquipment = held.equipmentSlot;
			var originWeapon = held.weaponSlot;

			model.detach(held);
			slots[slotIndex] = held.item;
			held.item.stackSize = 1;

			if (displaced) {
				if (originEquipment !== undefined) {
					model.equipment[parseKey(origin).character][originEquipment] = displaced;
				} else if (originWeapon !== undefined) {
					model.weapons[parseKey(origin).character][originWeapon] = displaced;
				} else {
					var pack = model.containers[origin];
					pack.items.push(displaced);
					displaced.uiSlot = model.firstFreeSlot(pack);
				}
			}
		};

		model.dropOnEquipment = (held, characterGuid, slotIndex) => {
			var why = model.rejection(characterGuid, rules.slotNameOf(slotIndex), held.item)
				|| model.displacedRejection(held, model.equipment[characterGuid][slotIndex]
					, {weaponSet: false, character: characterGuid, index: slotIndex});

			if (why) {
				return {ok: false, message: why};
			}

			swapInto(model.equipment[characterGuid], slotIndex, held);
			return {ok: true};
		};

		model.dropOnWeaponSet = (held, characterGuid, slotIndex) => {
			var sets = model.weapons[characterGuid];
			var displaced = sets[slotIndex];
			var partner = sets[slotIndex ^ 1];
			if (partner && partner.guid === held.item.guid) {
				partner = displaced;
			}

			var why = model.weaponRejection(characterGuid, slotIndex, held.item, partner)
				|| model.displacedRejection(held, displaced
					, {weaponSet: true, character: characterGuid, index: slotIndex});

			if (why) {
				return {ok: false, message: why};
			}

			swapInto(sets, slotIndex, held);
			return {ok: true};
		};

		model.moveToContainer = (held, key, slot) => {
			var target = parseKey(key);
			if (held.equipmentSlot !== undefined || held.weaponSlot !== undefined) {
				var pack = model.containers[key];
				if (pack.items.length >= pack.maxItems) {
					return {ok: false, message: model.fullMessage(key)};
				}

				model.detach(held);
				held.item.stackSize = 1;
				pack.items.push(held.item);
				held.item.uiSlot = model.slotOrFirstFree(pack, held.item, slot);
				return {ok: true};
			}

			var source = model.containers[held.key];
			var destination = model.containers[key];
			if (held.key !== key) {
				if (destination.items.length >= destination.maxItems) {
					return {ok: false, message: model.fullMessage(key)};
				}

				var cap = held.item.maxStack || 1;
				if (target.component !== STASH && held.item.stackSize > cap) {
					var part = shallowCopy(held.item, {guid: newGuid(), stackSize: cap, isNew: true});
					part.uiSlot = model.slotOrFirstFree(destination, part, slot);
					destination.items.push(part);
					held.item.stackSize -= cap;
					return {
						ok: true
						, message: held.item.displayName + ' stacks to ' + cap + ' outside the stash, so '
							+ cap + ' moved and ' + held.item.stackSize + ' stayed where they were.'
					};
				}

				source.items = source.items.filter(i => i.guid !== held.item.guid);
				destination.items.push(held.item);
			}

			held.item.uiSlot = model.slotOrFirstFree(destination, held.item, slot);
			return {ok: true};
		};

		model.applyStack = (item, rawAmount) => {
			if (!item || isNaN(rawAmount) || rawAmount < 0) {
				return false;
			}

			var amount = Math.min(rawAmount, model.stackCapFor(item));
			if (amount === 0) {
				var located = model.findItem(item.guid);
				if (located) {
					model.containers[located.key].items =
						model.containers[located.key].items.filter(i => i.guid !== item.guid);
				}
			} else {
				item.stackSize = amount;
			}

			return true;
		};

		model.addFromCatalog = (targetKey, item) => {
			if (!targetKey) {
				return {ok: false, message: 'Pick who should receive the item first.'};
			}

			var container = model.containers[targetKey];
			if (!container) {
				return {ok: false, message: 'That container is not available.'};
			}

			if (container.items.length >= container.maxItems) {
				return {ok: false, message: model.characterName(parseKey(targetKey).character) + "'s pack is full."};
			}

			var copy = shallowCopy(item, {
				guid: newGuid()
				, stackSize: 1
				, uiSlot: model.firstFreeSlot(container)
				, isNew: true
			});

			container.items.push(copy);
			return {ok: true, item: copy, message: 'Added ' + item.displayName + ' — Apply changes to write it to the save.'};
		};

		// ---- selling & tidying ------------------------------------------------

		model.sellableContainers = () => {
			var keys = [];
			(inventory().characters || []).forEach(character => {
				keys.push(containerKey(character.guid, character.packComponent));
				if (character.isPlayer) {
					keys.push(containerKey(character.guid, STASH));
				}
			});

			return keys.filter(key => model.containers[key]);
		};

		model.eachSellable = visit => {
			model.sellableContainers().forEach(key => {
				model.containers[key].items.forEach(item => visit(item, key));
			});
		};

		model.sellSelection = forSale => {
			var items = [];
			model.eachSellable(item => {
				if (forSale[item.guid]) items.push(item);
			});
			return items;
		};

		model.tidyStacks = () => {
			var merged = 0;
			model.sellableContainers().forEach(key => {
				var container = model.containers[key];
				var groups = {};

				container.items.forEach(item => {
					var cap = item.maxStack || 1;
					if (cap < 2) return;
					(groups[item.key] = groups[item.key] || []).push(item);
				});

				Object.keys(groups).forEach(name => {
					var lots = groups[name];
					if (lots.length < 2) return;

					var cap = parseKey(key).component === STASH
						? Infinity : (lots[0].maxStack || 1);
					var total = lots.reduce((sum, item) => sum + (item.stackSize || 1), 0);
					var wanted = Math.max(1, Math.ceil(total / cap));
					if (wanted >= lots.length) return;

					merged += lots.length - wanted;
					var left = total;
					lots.forEach((item, index) => {
						if (index < wanted) {
							item.stackSize = Math.min(cap, left);
							left -= item.stackSize;
							return;
						}

						container.items.splice(container.items.indexOf(item), 1);
					});
				});
			});

			return merged;
		};

		model.sell = forSale => {
			var items = model.sellSelection(forSale);
			if (items.length < 1) {
				return {ok: false, message: 'Pick something to sell first.'};
			}

			var total = 0;
			var units = 0;
			items.forEach(item => {
				var price = rules.sellValueOf(item);
				if (price > 0) {
					total += price;
					units += Math.max(1, item.stackSize || 1);
				}

				var key = null;
				model.sellableContainers().forEach(candidate => {
					if (model.containers[candidate].items.indexOf(item) >= 0) key = candidate;
				});

				if (key) {
					model.containers[key].items.splice(model.containers[key].items.indexOf(item), 1);
				}
			});

			model.sold.units += units;
			model.sold.total += total;
			return {
				ok: true
				, total: total
				, units: units
				, message: total > 0 ? undefined
					: 'Nothing picked has a price to sell it at, so it was removed for nothing.'
			};
		};

		model.saleWords = () =>
			model.sold.units + (model.sold.units === 1 ? ' item' : ' items') + ' for ' + model.sold.total + ' cp';

		model.stagedSale = () => ({units: model.sold.units, total: model.sold.total, words: model.saleWords()});

		// ---- change building & projection -------------------------------------

		model.buildChanges = () => {
			var unequips = [];
			var moves = [];
			var equips = [];
			var stillPresent = {};

			var emitUnequip = (owner, guid, index, weaponSet) => {
				var now = model.findItem(guid);
				stillPresent[guid] = !!now;

				var destCharacter = owner;
				var destComponent = model.packComponentOf(owner);
				var destSlot = -1;

				if (now && now.equipmentSlot === undefined && now.weaponSlot === undefined) {
					var where = parseKey(now.key);
					destCharacter = where.character;
					destComponent = where.component;
					destSlot = now.item.uiSlot;
				}

				var change = {
					character: owner
					, component: EQUIPMENT
					, itemGuid: guid
					, stackSize: 1
					, destCharacter: destCharacter
					, destComponent: destComponent
					, destSlot: destSlot
					, fromEquipmentSlot: index
				};
				if (weaponSet) {
					change.weaponSet = true;
				}
				unequips.push(change);
			};

			var emitEquip = (wearer, item, index, weaponSet) => {
				if (item.isNew) {
					moves.push({
						character: wearer
						, component: model.packComponentOf(wearer)
						, itemGuid: item.guid
						, stackSize: 1
						, destCharacter: wearer
						, destComponent: model.packComponentOf(wearer)
						, destSlot: -1
						, newItemPrefab: rules.prefabNameOf(item)
						, newItemPath: item.baseItem
					});
				}

				var was = model.original[item.guid];
				var change = {
					character: was && was.component !== EQUIPMENT ? was.character : wearer
					, component: was && was.component !== EQUIPMENT
						? was.component : model.packComponentOf(wearer)
					, itemGuid: item.guid
					, stackSize: 1
					, destCharacter: wearer
					, destComponent: EQUIPMENT
					, destSlot: -1
					, toEquipmentSlot: index
				};
				if (weaponSet) {
					change.weaponSet = true;
				}
				equips.push(change);
			};

			Object.keys(model.originalEquipment).forEach(owner => {
				model.originalEquipment[owner].forEach((guid, index) => {
					if (!guid) return;
					var current = model.equipment[owner][index];
					if (current && current.guid === guid) return;
					emitUnequip(owner, guid, index, false);
				});
			});

			Object.keys(model.containers).forEach(key => {
				var location = parseKey(key);
				model.containers[key].items.forEach(item => {
					stillPresent[item.guid] = true;
					if (item.isNew) {
						moves.push({
							character: location.character
							, component: location.component
							, itemGuid: item.guid
							, stackSize: item.stackSize
							, destCharacter: location.character
							, destComponent: location.component
							, destSlot: item.uiSlot
							, newItemPrefab: rules.prefabNameOf(item)
							, newItemPath: item.baseItem
						});
						return;
					}

					var was = model.original[item.guid];
					if (!was || was.component === EQUIPMENT) {
						return;
					}

					var moved = was.character !== location.character
						|| was.component !== location.component;
					if (!moved && was.stackSize === item.stackSize && was.uiSlot === item.uiSlot) {
						return;
					}

					moves.push({
						character: was.character
						, component: was.component
						, itemGuid: item.guid
						, stackSize: item.stackSize
						, destCharacter: location.character
						, destComponent: location.component
						, destSlot: item.uiSlot
					});
				});
			});

			Object.keys(model.originalWeapons).forEach(wielder => {
				model.originalWeapons[wielder].forEach((guid, index) => {
					if (!guid) return;
					var current = model.weapons[wielder][index];
					if (current && current.guid === guid) return;
					emitUnequip(wielder, guid, index, true);
				});
			});

			Object.keys(model.weapons).forEach(holder => {
				model.weapons[holder].forEach((item, index) => {
					if (!item) return;
					stillPresent[item.guid] = true;
					if (model.originalWeapons[holder][index] === item.guid) return;
					emitEquip(holder, item, index, true);
				});
			});

			Object.keys(model.equipment).forEach(wearer => {
				model.equipment[wearer].forEach((item, index) => {
					if (!item) return;
					stillPresent[item.guid] = true;
					if (model.originalEquipment[wearer][index] === item.guid) return;
					emitEquip(wearer, item, index, false);
				});
			});

			var removals = [];
			Object.keys(model.original).forEach(guid => {
				if (stillPresent[guid]) return;
				removals.push({
					character: model.original[guid].character
					, component: model.original[guid].component
					, itemGuid: guid
					, stackSize: 0
					, destCharacter: model.original[guid].character
					, destComponent: model.original[guid].component
					, destSlot: -1
				});
			});

			return unequips.concat(moves).concat(equips).concat(removals);
		};

		model.unapplied = () => model.buildChanges().length > 0;

		var nameInSave = guid => {
			var inv = inventory();
			var items = ((inv.stash || {}).items || []).slice();
			(inv.characters || []).forEach(character => {
				items.push.apply(items, (character.pack || {}).items || []);
				items.push.apply(items, (character.quickbar || {}).items || []);
				((character.equipment || {}).slots || []).forEach(slot => slot.item && items.push(slot.item));
				((character.equipment || {}).weaponSets || []).forEach(set =>
					['primary', 'secondary'].forEach(hand => set[hand] && items.push(set[hand])));
			});

			var found = items.filter(item => item.guid === guid)[0];
			return found ? found.displayName : '';
		};

		model.describeChanges = (changes, labelFn) => {
			var describeMoves = list => {
				var whose = [];
				list.forEach(change => whose.push(change.character, change.destCharacter));
				if (list.length !== 1) {
					return labelFn('Inventory', list.length, whose);
				}

				var change = list[0];
				var found = model.findItem(change.itemGuid);
				var name = (found && found.item.displayName) || nameInSave(change.itemGuid) || 'an item';

				if (change.newItemPrefab) {
					return 'Inventory: add ' + name;
				}
				if (change.stackSize <= 0) {
					return 'Inventory: remove ' + name;
				}
				if (change.destCharacter !== change.character || change.destComponent !== change.component) {
					return 'Inventory: ' + name + ' to ' + (change.destComponent === STASH
						? 'the stash' : model.characterName(change.destCharacter));
				}

				return 'Inventory: ' + name;
			};

			if (model.sold.units < 1) {
				return describeMoves(changes);
			}

			return changes.every(change => change.stackSize <= 0)
				? 'Sell ' + model.saleWords()
				: describeMoves(changes) + ', selling ' + model.saleWords();
		};

		model.everything = () => {
			if (!model.hasWorkingCopy()) {
				return null;
			}

			var found = [];
			Object.keys(model.containers).forEach(key => {
				var where = parseKey(key);
				var component = where.component === STASH ? 'stash'
					: where.component === QUICKBAR ? 'quick' : 'pack';

				model.containers[key].items.forEach(item => found.push({
					item: item, character: where.character, place: {component: component}
				}));
			});

			Object.keys(model.equipment).forEach(guid => model.equipment[guid].forEach((item, index) => {
				var slot = rules.slotNameOf(index);
				if (item) {
					found.push({item: item, character: guid, place: {component: 'worn', slot: slot}});
				}
			}));

			Object.keys(model.weapons).forEach(guid => model.weapons[guid].forEach((item, index) => {
				if (item) {
					found.push({
						item: item, character: guid
						, place: {component: 'weapon', set: Math.floor(index / 2) + 1}
					});
				}
			}));

			return found;
		};

		return model;
	};

	return {
		STASH: STASH
		, EQUIPMENT: EQUIPMENT
		, QUICKBAR: QUICKBAR
		, WEAPONS: WEAPONS
		, containerKey: containerKey
		, parseKey: parseKey
		, create: create
	};
})();

if (typeof module !== 'undefined' && module.exports) {
	module.exports = InventoryModel;
}
