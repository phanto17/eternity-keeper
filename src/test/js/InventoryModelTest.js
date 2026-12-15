'use strict';

var assert = require('assert');
var InventoryModel = require('../../ui/js/InventoryModel.js');

var passed = 0;
var failed = 0;

function test (name, fn) {
	try {
		fn();
		console.log('PASS ', name);
		passed++;
	} catch (e) {
		console.error('FAIL ', name, '-', e.message);
		failed++;
	}
}

function fixture () {
	var playerId = 'p1';
	var compId = 'c1';
	var save = {
		currency: 500
		, characters: [
			{
				GUID: playerId, name: 'Watcher', isMainCharacter: true
				, stats: {
					CharacterRace: {value: 'Human'}
					, CharacterClass: {value: 'Fighter'}
				}
			}
			, {
				GUID: compId, name: 'Aloth', isMainCharacter: false
				, stats: {
					CharacterRace: {value: 'Elf'}
					, CharacterClass: {value: 'Wizard'}
				}
			}
		]
		, inventory: {
			characters: [
				{
					guid: playerId, isPlayer: true, packComponent: 'PlayerInventory'
					, characterClass: 'Fighter', characterRace: 'Human'
					, unavailableSlots: ['Grimoire', 'Cape'], maxWeaponSets: 2
					, pack: {
						maxItems: 16
						, items: [
							{guid: 'g-ring', key: 'ring', displayName: 'Ring', baseItem: 'Items/Ring.prefab', stackSize: 1, uiSlot: 0, maxStack: 1, slots: ['RingRightHandSlot', 'RingLeftHandSlot'], sellValue: 50, value: 250, filter: 8}
							, {guid: 'g-axe', key: 'axe', displayName: 'Great Axe', baseItem: 'Items/Axe.prefab', stackSize: 1, uiSlot: 1, maxStack: 1, slots: ['PrimaryWeaponSlot', 'BothPrimaryAndSecondarySlot'], sellValue: 80, value: 400, filter: 1}
							, {guid: 'g-shield', key: 'shield', displayName: 'Shield', baseItem: 'Items/Shield.prefab', stackSize: 1, uiSlot: 2, maxStack: 1, slots: ['SecondaryWeaponSlot'], sellValue: 60, value: 300, filter: 2}
							, {guid: 'g-pot1', key: 'pot', displayName: 'Potion', baseItem: 'Items/Pot.prefab', stackSize: 3, uiSlot: 3, maxStack: 5, slots: [], sellValue: 10, value: 50, filter: 16}
							, {guid: 'g-pot2', key: 'pot', displayName: 'Potion', baseItem: 'Items/Pot.prefab', stackSize: 4, uiSlot: 4, maxStack: 5, slots: [], sellValue: 10, value: 50, filter: 16}
						]
					}
					, quickbar: {maxItems: 4, items: []}
					, equipment: {
						slots: new Array(11).fill(null).map(() => ({item: null}))
						, weaponSets: [{index: 0, primary: null, secondary: null}]
					}
				}
				, {
					guid: compId, isPlayer: false, packComponent: 'Inventory'
					, characterClass: 'Wizard', characterRace: 'Elf'
					, unavailableSlots: ['Pet', 'Cape'], maxWeaponSets: 2
					, pack: {
						maxItems: 16
						, items: [
							{guid: 'g-bound', key: 'sceptre', displayName: 'Bound Sceptre', baseItem: 'Items/Sceptre.prefab', stackSize: 1, uiSlot: 0, maxStack: 1, boundTo: compId, slots: ['PrimaryWeaponSlot'], sellValue: 0, value: 1200, filter: 1}
						]
					}
					, quickbar: {maxItems: 4, items: []}
					, equipment: {
						slots: new Array(11).fill(null).map(() => ({item: null}))
						, weaponSets: [{index: 0, primary: null, secondary: null}]
					}
				}
			]
			, stash: {
				maxItems: 9999
				, items: [
					{guid: 'g-lock1', key: 'lockpick', displayName: 'Lockpick', baseItem: 'Items/Lockpick.prefab', stackSize: 155, uiSlot: 0, maxStack: 5, slots: [], sellValue: 5, value: 25, filter: 128}
					, {guid: 'g-lock2', key: 'lockpick', displayName: 'Lockpick', baseItem: 'Items/Lockpick.prefab', stackSize: 2, uiSlot: 1, maxStack: 5, slots: [], sellValue: 5, value: 25, filter: 128}
				]
			}
		}
	};

	var model = InventoryModel.create(() => save);
	model.buildWorkingCopy();
	return {save: save, model: model, playerId: playerId, compId: compId};
}

test('tidyStacks respects pack caps and merges infinite stash stacks without loss', function () {
	var f = fixture();
	var merged = f.model.tidyStacks();
	assert.strictEqual(merged, 1);

	var stashKey = InventoryModel.containerKey(f.playerId, InventoryModel.STASH);
	assert.strictEqual(f.model.containers[stashKey].items.length, 1);
	assert.strictEqual(f.model.containers[stashKey].items[0].stackSize, 157);

	// 3 + 4 = 7 potions with maxStack 5 -> still needs 2 stacks (no merge in pack).
	var packKey = InventoryModel.containerKey(f.playerId, 'PlayerInventory');
	var pots = f.model.containers[packKey].items.filter(i => i.key === 'pot');
	assert.strictEqual(pots.length, 2);
});

test('moving an oversized stash stack to a pack splits at maxStack and leaves remainder', function () {
	var f = fixture();
	var held = f.model.findItem('g-lock1');
	var packKey = InventoryModel.containerKey(f.playerId, 'PlayerInventory');
	var outcome = f.model.moveToContainer(held, packKey, 10);

	assert.strictEqual(outcome.ok, true);
	assert.ok(outcome.message.indexOf('5 moved and 150 stayed') >= 0);
	assert.strictEqual(held.item.stackSize, 150);

	var changes = f.model.buildChanges();
	var added = changes.filter(c => c.newItemPrefab === 'Lockpick');
	assert.strictEqual(added.length, 1);
	assert.strictEqual(added[0].stackSize, 5);
});

test('weaponRejection enforces two-hander off-hand, partner conflict, locked sets and soulbinding', function () {
	var f = fixture();
	var axe = f.model.findItem('g-axe');
	var shield = f.model.findItem('g-shield');
	var bound = f.model.findItem('g-bound');

	// Two-hander in off-hand refused.
	assert.strictEqual(f.model.dropOnWeaponSet(axe, f.playerId, 1).ok, false);
	// Locked weapon set III (slot 4) refused.
	assert.strictEqual(f.model.dropOnWeaponSet(axe, f.playerId, 4).ok, false);
	// Soulbound to Aloth refused on Watcher.
	assert.strictEqual(f.model.dropOnWeaponSet(bound, f.playerId, 0).ok, false);

	// Equip two-hander in main hand OK, then shield in off-hand refused.
	assert.strictEqual(f.model.dropOnWeaponSet(axe, f.playerId, 0).ok, true);
	var conflict = f.model.dropOnWeaponSet(shield, f.playerId, 1);
	assert.strictEqual(conflict.ok, false);
	assert.ok(conflict.message.indexOf('Two-handed') >= 0);
});

test('catalog item equipped straight into a slot emits mint-move before equip', function () {
	var f = fixture();
	var packKey = InventoryModel.containerKey(f.playerId, 'PlayerInventory');
	var added = f.model.addFromCatalog(packKey, {
		key: 'new_ring', displayName: 'New Ring', baseItem: 'Items/New_Ring.prefab'
		, maxStack: 1, slots: ['RingRightHandSlot']
	});
	assert.strictEqual(added.ok, true);

	var held = f.model.findItem(added.item.guid);
	assert.strictEqual(f.model.dropOnEquipment(held, f.playerId, 4).ok, true);

	var changes = f.model.buildChanges();
	assert.strictEqual(changes.length, 2);
	assert.strictEqual(changes[0].newItemPrefab, 'New_Ring');
	assert.strictEqual(changes[1].toEquipmentSlot, 4);
});

test('selling removes items and tracks staged credit without mutating currency until Apply', function () {
	var f = fixture();
	var result = f.model.sell({'g-ring': true, 'g-axe': true});
	assert.strictEqual(result.ok, true);
	assert.strictEqual(result.total, 130);
	assert.strictEqual(result.units, 2);
	assert.strictEqual(f.save.currency, 500);
	assert.strictEqual(f.model.stagedSale().total, 130);

	var removals = f.model.buildChanges().filter(c => c.stackSize === 0);
	assert.strictEqual(removals.length, 2);
});

console.log('\n' + (passed + failed) + ' tests, ' + failed + ' failed');
process.exit(failed > 0 ? 1 : 0);
