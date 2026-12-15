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

// Loadout save, preview, and apply modal dialog controller extracted from
// InventoryEditor.
var LoadoutDialog = (function () {
	var create = (editor, model, onRedraw) => {
		var loadoutFile = null;
		var loadoutFrom = '';

		var loadoutRequest = extra => $.extend({
			GUID: editor.state.character
			, absolutePath: Eternity.SavedGame.state.info.absolutePath
			, savedYet: Eternity.Modifications.state.savedYet
		}, extra || {});

		var setBusy = busy => {
			editor.state.working = busy;
			UiWidgets.setModalBusy(
				editor.html.loadoutDialog
				, editor.html.loadoutConfirm
				, busy
				, '<i class="fa fa-spinner fa-pulse"></i> Working&hellip;'
				, '<i>&#10094;</i> Put it on <i>&#10095;</i>');
		};

		var renderButtons = () => {
			var staged = model.unapplied();
			[editor.html.invSaveLoadout, editor.html.invPutLoadout].forEach(button => {
				if (button.data('title') === undefined) {
					button.data('title', button.attr('title'));
				}

				button.prop('disabled', !!editor.state.working || staged || !editor.state.character)
					.attr('title', staged ? 'Apply or revert the changes first' : button.data('title'));
			});
		};

		var saveLoadout = () => {
			var name = model.characterName(editor.state.character);
			Rpc.call('exportLoadout', loadoutRequest({name: name}), {
				ignoreCancelled: true
				, onSuccess: saved => {
					onRedraw('Saved ' + name + '’s loadout, ' + saved.items
						+ (saved.items === 1 ? ' item' : ' items') + ', to ' + saved.file + '.');
				}
				, onFailure: (code, message) => onRedraw(message)
			});
		};

		var readLoadout = () => {
			var refused = Eternity.EditHistory && Eternity.EditHistory.refused();
			if (refused) {
				onRedraw(refused);
				return;
			}

			Rpc.call('readLoadout', loadoutRequest(), {
				ignoreCancelled: true
				, onSuccess: plan => showLoadout(plan)
				, onFailure: (code, message) => onRedraw(message)
			});
		};

		var showLoadout = plan => {
			var target = model.characterName(editor.state.character);
			loadoutFile = plan.file;
			loadoutFrom = plan.from;
			editor.html.loadoutSubject.text(plan.from + '’s gear'
				+ (plan.className ? ' (' + plan.className.toLowerCase() + ')' : '') + ', onto ' + target);

			var list = editor.html.loadoutList.empty();
			var row = (iconData, name, place, outcome, kind) => {
				var icon = $('<span class="ld-icon">');
				if (iconData) {
					icon.append($('<img alt="">').attr('src', 'data:image/png;base64,' + iconData));
				}

				list.append($('<div class="ld-row">').addClass(kind || '').append(icon
					, $('<span class="ld-what">').append(
						$('<span class="ld-name">').text(name), $('<span class="ld-place">').text(place))
					, $('<span class="ld-outcome">').text(outcome)));
			};

			(plan.items || []).forEach(item => row(item.icon ? (plan.icons || {})[item.icon] : null
				, item.name + (item.stack > 1 ? ' ×' + item.stack : '')
				, item.place
				, !item.fits ? 'Left out: ' + item.reason
					: item.replaces ? 'Replaces ' + item.replaces : 'Into an empty slot'
				, item.fits ? '' : 'ld-skipped'));

			(plan.cleared || []).forEach(item =>
				row(null, item.name, 'comes off its weapon set', 'To the stash', 'ld-cleared'));

			var none = plan.fitting < 1;
			setBusy(false);
			editor.html.loadoutStatus.text(none ? 'None of it can go on ' + target + '.' : '')
				.toggleClass('ld-failed', none).toggle(none);
			editor.html.loadoutConfirm.prop('disabled', none);
			editor.html.loadoutDialog.modal({backdrop: 'static', keyboard: false});
		};

		var putLoadout = () => {
			var refused = Eternity.EditHistory && Eternity.EditHistory.refused();
			if (refused) {
				editor.html.loadoutStatus.text(refused).addClass('ld-failed').show();
				return;
			}

			var target = editor.state.character;
			var name = model.characterName(target);
			if (!loadoutFile || !target) {
				return;
			}

			SaveMutation.apply({
				handler: 'applyLoadout'
				, payload: {GUID: target, file: loadoutFile}
				, label: 'Put ' + loadoutFrom + '’s loadout on ' + name
				, fullRender: true
				, renderState: {
					activeCharacter: Eternity.SavedGame.state.activeCharacter
					, view: Eternity.SavedGame.views.INVENTORY
				}
				, onStart: () => {
					setBusy(true);
					editor.html.loadoutStatus.text('Putting it on…').removeClass('ld-failed').show();
				}
				, onReset: () => {
					setBusy(false);
					editor.html.loadoutDialog.modal('hide');
					editor.reset();
					editor.state.working = false;
				}
				, onApplied: () => {
					editor.setStatus('Put the loadout on ' + name + '; whatever it replaced is in the stash. '
						+ 'Save to write it to a file.');
				}
				, onFailure: (code, message) => {
					setBusy(false);
					editor.html.loadoutStatus.text(message).addClass('ld-failed').show();
				}
			});
		};

		return {
			renderButtons: renderButtons
			, saveLoadout: saveLoadout
			, readLoadout: readLoadout
			, showLoadout: showLoadout
			, putLoadout: putLoadout
		};
	};

	return {create: create};
})();
