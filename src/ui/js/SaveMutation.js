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

// Canonical Apply sequence for every save-mutating tab and dialog.
//
// Centralises: optional draft refusal guard, RPC call, pre-adopt hook (e.g.
// sale credit), SavedGame.adopt(), caller state reset, SavedGame redraw BEFORE
// Modifications.transition({modifications: true}) (so EditHistory.notice()
// always sees the adopted saveData rather than the stale pre-Apply copy), and
// post-Apply status feedback.
var SaveMutation = (function () {
	var apply = options => {
		if (options.requireNoDrafts && Eternity.EditHistory && Eternity.EditHistory.refused()) {
			return false;
		}

		if (options.onStart) {
			options.onStart();
		}

		var payload = $.extend({
			oldSave: Eternity.SavedGame.state.info.absolutePath
			, savedYet: Eternity.Modifications.state.savedYet
		}, options.payload || {});

		Rpc.call(options.handler, payload, {
			rejectErrorField: !!options.rejectErrorField
			, fallbackError: options.fallbackError
			, onSuccess: parsed => {
				if (options.beforeAdopt) {
					options.beforeAdopt(parsed);
				}

				var label = typeof options.label === 'function'
					? options.label(parsed) : options.label;
				var updated = Eternity.SavedGame.adopt(parsed, label, options.extra);

				if (options.onReset) {
					options.onReset(updated, parsed);
				}

				// Redraw SavedGame with the adopted saveData BEFORE arming
				// Modifications so EditHistory.notice() inspects the new tree.
				if (options.fullRender) {
					var renderState = $.extend({
						saveData: updated
						, info: Eternity.SavedGame.state.info
					}, options.renderState || {});
					Eternity.SavedGame.render(renderState);
				} else {
					Eternity.SavedGame.transition($.extend({
						saveData: updated
					}, options.renderState || {}));
				}

				if (options.markModified !== false) {
					Eternity.Modifications.transition({modifications: true});
				}

				if (options.onApplied) {
					options.onApplied(updated, parsed);
				}
			}
			, onFailure: (code, message) => {
				if (options.onFailure) {
					options.onFailure(code, message);
				} else {
					Eternity.GenericError.render({msg: message});
				}
			}
		});

		return true;
	};

	return {apply: apply};
})();
