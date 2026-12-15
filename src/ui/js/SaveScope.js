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

// Shared value comparison, cloning, and saveData traversal helpers used by
// SaveMerge, SaveHistory, and PanelChanges so all three agree on the scopes
// that Save writes (invariant 12).
var SaveScope = (function () {
	// The raw table hands back strings for numbers it never touched, so loose
	// string equality defines "unchanged" for scalars while objects compare by
	// JSON value.
	var same = (a, b) => {
		if (a === b) {
			return true;
		}

		if (a === null || a === undefined || b === null || b === undefined) {
			return false;
		}

		if (typeof a === 'object' || typeof b === 'object') {
			return JSON.stringify(a) === JSON.stringify(b);
		}

		return String(a) === String(b);
	};

	var copy = value => value !== null && value !== undefined && typeof value === 'object'
		? JSON.parse(JSON.stringify(value)) : value;

	/** Extracts plain values from a `{key: {type, value}}` bag without wrappers. */
	var valuesOf = bag => {
		var out = {};
		Object.keys(bag || {}).forEach(key => {
			var entry = bag[key];
			if (entry && typeof entry === 'object' && 'value' in entry) {
				out[key] = copy(entry.value);
			}
		});

		return out;
	};

	/** Walks `{objectName: {componentName: bag}}` calling `visit(object, component, bag)`. */
	var walkGlobals = (globals, visit) => {
		Object.keys(globals || {}).forEach(object => {
			Object.keys(globals[object] || {}).forEach(component => {
				visit(object, component, globals[object][component]);
			});
		});
	};

	var characterByGuid = (save, guid) => {
		var characters = (save && save.characters) || [];
		for (var i = 0; i < characters.length; i++) {
			if (characters[i].GUID === guid) {
				return characters[i];
			}
		}

		return null;
	};

	return {
		same: same
		, copy: copy
		, valuesOf: valuesOf
		, walkGlobals: walkGlobals
		, characterByGuid: characterByGuid
	};
})();

if (typeof module !== 'undefined' && module.exports) {
	module.exports = SaveScope;
}
