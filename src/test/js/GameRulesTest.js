'use strict';

var assert = require('assert');
var GameRules = require('../../ui/js/GameRules.js');
var SaveScope = require('../../ui/js/SaveScope.js');
var Rpc = require('../../ui/js/Rpc.js');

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

test('triangular skill point and rank math round-trips', function () {
	assert.strictEqual(GameRules.pointsForRank(0), 0);
	assert.strictEqual(GameRules.pointsForRank(1), 1);
	assert.strictEqual(GameRules.pointsForRank(5), 15);
	assert.strictEqual(GameRules.pointsForRank(20), 210);

	for (var r = 0; r <= GameRules.MAX_SKILL_RANK; r++) {
		assert.strictEqual(GameRules.rankForPoints(GameRules.pointsForRank(r)), r);
	}
	// Spare points below next rank stay at current rank.
	assert.strictEqual(GameRules.rankForPoints(14), 4);
	assert.strictEqual(GameRules.rankForPoints(-5), 0);
});

test('unavailableSlotsNow reflects live Godlike and Wizard changes while preserving Pet', function () {
	var humanFighter = {
		stats: {
			CharacterRace: {value: 'Human'}
			, CharacterClass: {value: 'Fighter'}
		}
	};
	var slots = GameRules.unavailableSlotsNow(humanFighter, ['Pet', 'Cape', 'Grimoire']);
	assert.ok(slots.indexOf('Pet') >= 0);
	assert.ok(slots.indexOf('Cape') >= 0);
	assert.ok(slots.indexOf('Grimoire') >= 0);
	assert.ok(slots.indexOf('Head') < 0);

	var godlikeWizard = {
		stats: {
			CharacterRace: {value: 'Godlike'}
			, CharacterClass: {value: 'Wizard'}
		}
	};
	var wizSlots = GameRules.unavailableSlotsNow(godlikeWizard, ['Cape', 'Grimoire']);
	assert.ok(wizSlots.indexOf('Head') >= 0);
	assert.ok(wizSlots.indexOf('Grimoire') < 0);
	assert.ok(wizSlots.indexOf('Pet') < 0);
});

test('isJunk protects quest items, enchanted gear, uniques, consumables, grimoires and pets', function () {
	assert.strictEqual(GameRules.isJunk({
		quest: false, sellValue: 40, value: 200, quality: '', filter: 1, slots: ['PrimaryWeaponSlot']
	}), true);

	assert.strictEqual(GameRules.isJunk({
		quest: true, sellValue: 40, value: 200, quality: '', filter: 1, slots: []
	}), false);

	assert.strictEqual(GameRules.isJunk({
		quest: false, sellValue: 200, value: 1000, quality: '', filter: 1, slots: []
	}), false);

	assert.strictEqual(GameRules.isJunk({
		quest: false, sellValue: 40, value: 200, quality: 'unique', filter: 1, slots: []
	}), false);

	assert.strictEqual(GameRules.isJunk({
		quest: false, sellValue: 20, value: 100, quality: '', filter: 1, slots: ['GrimoireSlot']
	}), false);

	assert.strictEqual(GameRules.isJunk({
		quest: false, sellValue: 20, value: 100, quality: '', filter: 16, slots: []
	}), false);
});

test('SaveScope same/copy/valuesOf/walkGlobals agree on wrapped scalar bags', function () {
	assert.strictEqual(SaveScope.same(5, '5'), true);
	assert.strictEqual(SaveScope.same(null, undefined), false);
	assert.strictEqual(SaveScope.same({a: 1}, {a: 1}), true);

	var bag = {
		BaseMight: {type: 'java.lang.Integer', value: 14}
		, Nested: {type: 'x', value: {k: 1}}
	};
	var values = SaveScope.valuesOf(bag);
	assert.strictEqual(values.BaseMight, 14);
	values.Nested.k = 99;
	assert.strictEqual(bag.Nested.value.k, 1);

	var visited = [];
	SaveScope.walkGlobals({Global: {GameState: bag}}, function (o, c) {
		visited.push(o + '.' + c);
	});
	assert.deepStrictEqual(visited, ['Global.GameState']);
});

test('Rpc.parseError extracts JSON error field and tolerates plain text', function () {
	assert.strictEqual(Rpc.parseError('{"error":"Disk full"}'), 'Disk full');
	assert.strictEqual(Rpc.parseError('Plain failure message'), 'Plain failure message');
	assert.strictEqual(Rpc.parseError('', 'Fallback'), 'Fallback');
});

console.log('\n' + (passed + failed) + ' tests, ' + failed + ' failed');
process.exit(failed > 0 ? 1 : 0);
