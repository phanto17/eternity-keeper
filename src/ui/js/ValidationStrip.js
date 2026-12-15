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

// Renders the save-level structural validation banner produced by
// PacketInvariants when SavedGameOpener opens a save.
var ValidationStrip = (function () {
	var LABELS = {
		DUPLICATE_OBJECT_ID: 'Two objects share an ID'
		, INSTANCE_ID_MISMATCH: 'An object disagrees with its own ID'
		, ITEM_LIST_LENGTH: 'An inventory\'s two lists are different lengths'
		, UNRESOLVED_ITEM: 'A carried item has no object of its own'
		, UNRESOLVED_EQUIPMENT: 'A worn item has no object of its own'
		, OBJECT_COUNT: 'The file\'s object count is wrong'
		, SHORT_READ: 'Part of the file could not be read'
		, TYPE_MISMATCH: 'A property holds a value of the wrong type'
		, LIST_CAPACITY: 'A list\'s capacity is smaller than its item count'
	};

	var render = (html, validation) => {
		var problems = (validation || {}).problems || [];
		var list = html.saveWarningList.empty();

		if (problems.length < 1) {
			html.saveWarning.hide();
			return;
		}

		html.saveWarning.show();
		html.saveWarningHead.text(problems.some(problem => problem.kind === 'SHORT_READ')
			? 'Part of this save could not be read'
			: problems.length === 1
				? 'This save contradicts itself in one place'
				: 'This save contradicts itself in ' + problems.length + ' places');

		var byKind = {};
		problems.forEach(problem => {
			byKind[problem.kind] = byKind[problem.kind] || [];
			byKind[problem.kind].push(problem);
		});

		Object.keys(byKind).forEach(kind => {
			var group = byKind[kind];
			var row = $('<div>').addClass('save-warning-row');

			row.append($('<span>')
				.addClass('save-warning-kind')
				.text((LABELS[kind] || kind)
					+ (group.length > 1 ? ' (×' + group.length + ')' : '')));

			row.append($('<span>')
				.addClass('save-warning-detail')
				.text(group[0].objectName
					? group[0].objectName + ' — ' + group[0].detail
					: group[0].detail));

			list.append(row);
		});

		list.append($('<div>')
			.addClass('save-warning-note')
			.text('The game drops what it cannot resolve, usually without an error. '
				+ 'If this appeared after an edit, undo it by reopening the save '
				+ 'rather than writing this one out. Full detail is in eternity.log (Settings shows where it is).'));
	};

	return {render: render};
})();
