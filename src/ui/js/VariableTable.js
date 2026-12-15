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

// Shared editable variable table used by both the Raw stats view and the
// Globals view in SavedGame.
var VariableTable = (function () {
	var sortData = unsorted => {
		var sortable = [];
		for (var k in unsorted) {
			if (!unsorted.hasOwnProperty(k)) {
				continue;
			}

			sortable.push([k, unsorted[k]]);
		}

		sortable.sort((a, b) => a[0].toLowerCase() > b[0].toLowerCase() ? 1 : -1);
		return sortable;
	};

	var createEnumEditor = (enumValues, initialValue) => {
		return $('<select></select>')
			.addClass('form-control')
			.append(enumValues.map(v =>
				$('<option></option>').prop('selected', v == initialValue).text(v).val(v)));
	};

	var createRow = (key, fullkey, value, locked, onUpdate) => {
		var row = $('<tr></tr>');
		var keyCol = $('<td></td>');
		var valCol = $('<td></td>');
		var editor;

		if (String(key).length < 1) {
			keyCol.text('(unnamed)').addClass('raw-unnamed').attr(
				'title', 'This variable has no name in the save.');
		} else {
			keyCol.text(key);
		}

		valCol.data('key', key);
		valCol.data('fullkey', fullkey);

		if (locked) {
			valCol.text(value.value)
				.addClass('raw-locked')
				.attr('title', 'The game recalculates companion attributes from their '
					+ 'template on load; this value cannot be edited.');
			row.append(keyCol, valCol);
			return row;
		}

		if (value.type === 'java.lang.Boolean') {
			editor = createEnumEditor(['true', 'false'], value.value);
			valCol.append(editor);
			editor.change(onUpdate);
		} else if (Eternity.structures && Eternity.structures[value.type] !== undefined) {
			editor = createEnumEditor(Eternity.structures[value.type], value.value);
			valCol.append(editor);
			editor.change(onUpdate);
		} else {
			valCol.prop('contenteditable', true);
			valCol.text(value.value);
			valCol.keyup(onUpdate);
		}

		row.append(keyCol, valCol);
		return row;
	};

	var populateGlobals = (table, globals, onUpdate) => {
		var tbody = table.find('tbody').empty();
		var flat = flattenObject(globals || {}, 2) || [];
		var tuples = [];

		flat.forEach(tuple => {
			for (var key in tuple[1]) {
				if (!tuple[1].hasOwnProperty(key)) {
					continue;
				}

				tuples.push([tuple[0], key, tuple[1][key]]);
			}
		});

		tuples.sort((a, b) => a[1].toLowerCase() > b[1].toLowerCase() ? 1 : -1);
		tuples.forEach(tuple => {
			tbody.append(createRow(tuple[1], tuple[0] + '.' + tuple[1], tuple[2], false, onUpdate));
		});
	};

	var populateRaw = (table, stats, importantStats, isLocked, onUpdate) => {
		var sorted = sortData(stats || {});
		var tbody = table.find('tbody').empty();

		var sectionHeader = text =>
			$('<tr>').addClass('raw-section-header')
				.append($('<td>').attr('colspan', 2).text(text));

		var pinned = importantStats.filter(stat => stats && stats[stat] !== undefined);
		if (pinned.length > 0) {
			tbody.append(sectionHeader('Most useful'));
			pinned.forEach(stat =>
				tbody.append(createRow(stat, stat, stats[stat], isLocked(stat), onUpdate)));
			tbody.append(sectionHeader('All stats (A–Z)'));
		}

		sorted.forEach(tuple => {
			var stat = tuple[0];
			if (pinned.indexOf(stat) < 0) {
				tbody.append(createRow(stat, stat, tuple[1], isLocked(stat), onUpdate));
			}
		});

		return sorted;
	};

	var filter = (search, table) => {
		var searchString = (search.val() || '').toLowerCase();
		if (searchString.length < 1) {
			table.find('tbody tr').show();
			return;
		}

		var matches = table.find('td:last-child').filter((i, el) => {
			var key = $(el).data('key');
			return key && String(key).toLowerCase().indexOf(searchString) >= 0;
		});

		table.find('tbody tr').hide();
		matches.each((i, el) => $(el).parent().show());
	};

	return {
		sortData: sortData
		, createRow: createRow
		, populateGlobals: populateGlobals
		, populateRaw: populateRaw
		, filter: filter
	};
})();
