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

// Small reusable UI widgets shared across tabs and modal dialogs.
var UiWidgets = (function () {
	var debounce = (fn, waitMs) => {
		var timer = null;
		return function () {
			var ctx = this;
			var args = arguments;
			window.clearTimeout(timer);
			timer = window.setTimeout(() => fn.apply(ctx, args), waitMs);
		};
	};

	/**
	 * Renders a row of toggleable icon filter buttons (stash, item browser,
	 * vendor filter) where clicking the active category clears it back to 0.
	 */
	var renderFilterBar = (host, categories, activeValue, onPick) => {
		host.empty();
		categories.forEach(category => {
			var button = $('<button>')
				.addClass('inv-filter')
				.attr('type', 'button')
				.attr('title', category.label)
				.append($('<i>').addClass('fa ' + category.icon));

			if (activeValue === category.value) {
				button.addClass('inv-filter-on');
			}

			button.on('click', () => {
				onPick(activeValue === category.value ? 0 : category.value);
			});

			host.append(button);
		});
	};

	/** Locks dismiss controls and swaps the primary button spinner while a modal works. */
	var setModalBusy = (dialog, confirmBtn, busy, busyHtml, idleHtml) => {
		if (dialog) {
			dialog.find('[data-dismiss="modal"]').prop('disabled', !!busy);
		}
		if (confirmBtn) {
			confirmBtn.prop('disabled', !!busy).html(busy ? busyHtml : idleHtml);
		}
	};

	return {
		debounce: debounce
		, renderFilterBar: renderFilterBar
		, setModalBusy: setModalBusy
	};
})();
