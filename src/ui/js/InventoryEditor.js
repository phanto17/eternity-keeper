/**
 *  Eternity Keeper, a Pillars of Eternity save game editor.
 *  Copyright (C) 2015 the authors.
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

// The Inventory view: paper doll, quickbar, weapon sets, party packs, shared
// stash, catalog item browser, sell mode, and stack-quantity dialog.
// Pure inventory state, rules, and diff building live in InventoryModel;
// loadout file export/preview/apply lives in LoadoutDialog.
var InventoryEditor = function () {
	var self = this;

	var defaultState = {
		enabled: false
		, character: false     // GUID of the party member whose doll is shown
		, working: false
	};

	self.state = $.extend({}, defaultState);
	self.html = {};

	var saveData = () => Eternity.SavedGame.state.saveData || {};
	var inventory = () => saveData().inventory || {};
	var icons = () => inventory().icons || {};

	var model = InventoryModel.create(saveData);
	var STASH = InventoryModel.STASH;
	var EQUIPMENT = InventoryModel.EQUIPMENT;
	var QUICKBAR = InventoryModel.QUICKBAR;
	var WEAPONS = InventoryModel.WEAPONS;
	var containerKey = InventoryModel.containerKey;
	var parseKey = InventoryModel.parseKey;

	// View-only UI state.
	var selected = null;      // {key, itemGuid} of the item "in hand"
	var revealed = null;      // {guid, until}: the item the finder points at
	var stackTarget = null;   // item being edited in the quantity panel
	var stashFilter = 0;      // ItemFilterType currently toggled on, 0 = all
	var browseFilter = 0;
	var browseOffset = 0;
	var browseTotal = 0;
	var browseLimit = 60;
	var browseItems = [];
	var sellMode = false;
	var forSale = {};         // itemGuid -> true, across every pack and the stash
	var dropped = '';         // why a staged draft is gone, said until something is done here
	var clickTimer = null;

	var TOOLTIP_BREAK = String.fromCharCode(10);
	var TILE_SPAN = 46;       // 42px tile + 4px margin
	var BROWSE_ROWS = 2;

	// ---- rendering helpers --------------------------------------------------

	var iconFor = item => {
		if (!item) {
			return null;
		}

		var data = item.icon || (item.key ? icons()[item.key] : null);
		return data ? 'data:image/png;base64,' + data : null;
	};

	var decorateForSale = (tile, item) => {
		if (!sellMode || !item) {
			return;
		}

		if (item.quest || (item.sellValue || 0) < 1) {
			tile.addClass('inv-tile-unsellable');
			return;
		}

		tile.addClass('inv-tile-sellable');
		if (forSale[item.guid]) {
			tile.addClass('inv-tile-for-sale');
		}
	};

	var tileFor = (item, options) => {
		options = options || {};
		var tile = $('<div>').addClass('inv-tile');

		if (!item) {
			return tile.addClass('inv-tile-empty');
		}

		tile.attr('data-guid', item.guid);
		if (revealed && revealed.guid === item.guid && Date.now() < revealed.until) {
			tile.addClass('inv-tile-found');
		}

		var source = iconFor(item);
		if (source) {
			tile.append($('<img>').attr('src', source).addClass('inv-tile-icon'));
		} else {
			tile.append($('<span>').addClass('inv-tile-fallback')
				.text((item.displayName || '?').substring(0, 2)));
		}

		if (item.stackSize > 1) {
			tile.append($('<span>').addClass('inv-tile-count').text(item.stackSize));
		}
		if (item.quest) {
			tile.addClass('inv-tile-quest');
		}
		if (item.quality) {
			tile.addClass('inv-quality-' + item.quality);
		}

		var hint = options.readOnly
			? ''
			: (sellMode
				? (item.quest
					? TOOLTIP_BREAK + 'Quest item, which the game will not sell'
					: ((item.sellValue || 0) > 0
						? TOOLTIP_BREAK + 'Sells for ' + GameRules.sellValueOf(item) + ' cp'
						: TOOLTIP_BREAK + 'Worth nothing to a store'))
				: TOOLTIP_BREAK + 'Click to pick up, double-click for quantity');

		tile.attr('title', (item.displayName || item.baseItem)
			+ (item.stackSize > 1 ? ' ×' + item.stackSize : '')
			+ hint);

		return tile;
	};

	var bindTile = (tile, key, slot, item) => {
		tile.on('click', () => {
			if (clickTimer) {
				return;
			}

			clickTimer = window.setTimeout(() => {
				clickTimer = null;
				onTileClick(key, slot, item);
			}, 220);
		});

		tile.on('dblclick', () => {
			if (clickTimer) {
				window.clearTimeout(clickTimer);
				clickTimer = null;
			}

			onTileDoubleClick(item);
		});
	};

	var renderGrid = (host, key, slotCount) => {
		var container = model.containers[key];
		if (!container) {
			return;
		}

		var bySlot = {};
		container.items.forEach(item => { bySlot[item.uiSlot] = item; });

		for (var slot = 0; slot < slotCount; slot++) {
			var item = bySlot[slot] || null;
			var tile = tileFor(item);

			if (item && selected && selected.itemGuid === item.guid) {
				tile.addClass('inv-tile-selected');
			}

			decorateForSale(tile, item);
			bindTile(tile, key, slot, item);
			host.append(tile);
		}
	};

	var renderDoll = () => {
		var guid = self.state.character;
		var character = model.characterInfo(guid);

		self.html.invCharacterName.text(model.characterName(guid));
		self.html.invPortrait.empty();
		self.html.invSlotsLeft.empty();
		self.html.invSlotsRight.empty();
		self.html.invQuickSlots.empty();
		self.html.invWeaponSets.empty();

		var portrait = model.characterPortrait(guid);
		if (portrait) {
			self.html.invPortrait.append(
				$('<img>').attr('src', 'data:image/png;base64,' + portrait));
		}

		if (!character) {
			return;
		}

		var worn = model.equipment[guid] || [];
		var equipmentKey = containerKey(guid, EQUIPMENT);

		var renderSlots = (host, names) => {
			names.forEach(name => {
				var index = GameRules.SLOT_INDEX[name];
				var item = worn[index] || null;
				var available = model.slotAvailable(guid, name);
				var tile = tileFor(item);

				if (!available) {
					tile.addClass('inv-tile-blocked')
						.attr('title', model.rejection(guid, name, {displayName: '', slots: []}));
				} else {
					if (item && selected && selected.itemGuid === item.guid) {
						tile.addClass('inv-tile-selected');
					}
					bindTile(tile, equipmentKey, index, item);
				}

				if (!item && available) {
					tile.attr('title', GameRules.SLOT_TITLES[name] || name);
				}

				host.append($('<div>').addClass('inv-equip-slot')
					.attr('data-slot', name)
					.append(tile)
					.append($('<span>').addClass('inv-slot-label')
						.text(GameRules.SLOT_LABELS[name] || name)));
			});
		};

		renderSlots(self.html.invSlotsLeft, GameRules.DOLL_LEFT);
		renderSlots(self.html.invSlotsRight, GameRules.DOLL_RIGHT);

		var quickKey = containerKey(guid, QUICKBAR);
		var quick = model.containers[quickKey];
		if (quick) {
			renderGrid(self.html.invQuickSlots, quickKey, quick.maxItems);
		}

		var sets = model.weapons[guid] || [];
		var weaponsKey = containerKey(guid, WEAPONS);
		var usableSets = model.weaponSetLimit(guid);

		for (var s = 0; s < 4; s++) {
			var locked = s >= usableSets;
			var row = $('<div>').addClass('inv-weapon-set')
				.append($('<span>').addClass('inv-weapon-index').text(GameRules.SET_NAMES[s]));

			if (s === character.equipment.selectedSet) {
				row.addClass('inv-weapon-set-active');
			}
			if (locked) {
				row.addClass('inv-weapon-set-locked');
			}

			(function (setIndex, isLocked) {
				[0, 1].forEach(hand => {
					var index = setIndex * 2 + hand;
					var item = sets[index] || null;
					var tile = tileFor(item);

					if (isLocked) {
						tile.addClass('inv-tile-blocked').attr('title',
							model.characterName(guid) + ' has not unlocked weapon set '
							+ GameRules.SET_NAMES[setIndex]
							+ ' — it takes a talent to open the third and fourth.');
					} else {
						if (item && selected && selected.itemGuid === item.guid) {
							tile.addClass('inv-tile-selected');
						}
						bindTile(tile, weaponsKey, index, item);
					}

					row.append(tile);
				});
			})(s, locked);

			self.html.invWeaponSets.append(row);
		}
	};

	var renderPacks = () => {
		self.html.invPacks.empty();

		model.sortedCharacters().forEach(character => {
			var key = containerKey(character.guid, character.packComponent);
			var container = model.containers[key];
			if (!container) {
				return;
			}

			var row = $('<div>').addClass('inv-pack-row');
			if (character.guid === self.state.character) {
				row.addClass('inv-pack-row-active');
			}

			var head = $('<div>').addClass('inv-pack-owner')
				.append($('<span>').addClass('inv-pack-owner-name')
					.text(model.characterName(character.guid)))
				.append($('<span>').addClass('inv-count')
					.text(container.items.length + '/' + container.maxItems))
				.on('click', () => Eternity.SavedGame.switchCharacter(character.guid));

			var portrait = model.characterPortrait(character.guid);
			if (portrait) {
				head.prepend($('<img>').addClass('inv-pack-portrait')
					.attr('src', 'data:image/png;base64,' + portrait));
			}

			var grid = $('<div>').addClass('inv-grid');
			renderGrid(grid, key, container.maxItems);

			self.html.invPacks.append(row.append(head).append(grid));
		});
	};

	var renderStash = () => {
		var player = (inventory().characters || []).filter(c => c.isPlayer)[0];
		self.html.invStashGrid.empty();

		if (!player) {
			return;
		}

		var key = containerKey(player.guid, STASH);
		var container = model.containers[key];
		if (!container) {
			return;
		}

		UiWidgets.renderFilterBar(self.html.invStashFilters, GameRules.FILTERS, stashFilter, picked => {
			stashFilter = picked;
			renderStash();
		});

		var filter = (self.html.invStashSearch.val() || '').toLowerCase();
		var sorted = container.items.slice()
			.sort((a, b) => (a.displayName || '').localeCompare(b.displayName || ''));

		if (stashFilter) {
			sorted = sorted.filter(item => (item.filter || 0) === stashFilter);
		}

		var shown = 0;
		sorted.forEach(item => {
			if (filter && (item.displayName || '').toLowerCase().indexOf(filter) < 0) {
				return;
			}

			var tile = tileFor(item);
			if (selected && selected.itemGuid === item.guid) {
				tile.addClass('inv-tile-selected');
			}

			decorateForSale(tile, item);
			bindTile(tile, key, item.uiSlot, item);
			self.html.invStashGrid.append(tile);
			shown++;
		});

		var total = container.items.length;
		self.html.invStashCount.text(shown < total
			? shown + ' of ' + total + ' items' : total + ' items');

		if (!filter) {
			var empty = $('<div>').addClass('inv-tile inv-tile-empty');
			empty.on('click', () => onTileClick(key, -1, null));
			self.html.invStashGrid.append(empty);
		}
	};

	var renderSellBar = () => {
		self.html.invSellMode.toggleClass('inv-mode-on', sellMode);
		self.html.invSellMode.text(sellMode ? 'Done selling' : 'Sell items');

		if (!sellMode) {
			self.html.invSellBar.hide();
			return;
		}

		var items = model.sellSelection(forSale);
		var total = 0;
		items.forEach(item => { total += GameRules.sellValueOf(item); });

		var sellable = 0;
		model.eachSellable(item => { if (GameRules.isJunk(item)) sellable++; });

		self.html.invSellBar.show();
		self.html.invSellSummary.text(items.length < 1
			? 'Click items to sell them — ' + sellable
				+ ' unenchanted piece(s) of gear look like junk'
			: GameRules.unitsIn(items) + ' item(s) selected · +' + total
				+ " cp to the party's money");

		self.html.invSellConfirm.prop('disabled', items.length < 1);
	};

	var renderCarry = () => {
		var bar = self.html.invCarry.empty();
		if (!selected) {
			bar.removeClass('inv-carry-on');
			return;
		}

		var held = model.findItem(selected.itemGuid);
		if (!held) {
			bar.removeClass('inv-carry-on');
			return;
		}

		var source = iconFor(held.item);
		bar.addClass('inv-carry-on')
			.append($('<span>').addClass('inv-carry-label').text('Carrying'));

		if (source) {
			bar.append($('<img>').addClass('inv-carry-icon').attr('src', source));
		}

		bar.append($('<span>').addClass('inv-carry-name').text(held.item.displayName))
			.append($('<span>').addClass('inv-carry-hint')
				.text('click a slot to place it · Esc to put it back'))
			.append($('<button>').addClass('inv-carry-drop').attr('type', 'button')
				.text('Cancel')
				.on('click', () => {
					selected = null;
					redraw();
				}));
	};

	var identityWarning = () => {
		var guid = self.state.character;
		var info = model.characterInfo(guid);
		var stats = model.lookupCharacter(guid);
		if (!info || !stats) {
			return null;
		}

		var was = (info.unavailableSlots || []).slice().sort().join(',');
		var now = GameRules.unavailableSlotsNow(stats, info.unavailableSlots).sort().join(',');
		if (was === now) {
			return null;
		}

		return 'These slots follow an unsaved change to '
			+ model.characterName(guid) + '\u2019s class or race. Save the character '
			+ 'edit too \u2014 Apply here writes the items, but only Save writes '
			+ 'who they belong to.';
	};

	var saleNote = () => model.sold.units < 1 ? null
		: 'Sold ' + model.saleWords() + '. Apply changes takes '
			+ (model.sold.units === 1 ? 'it' : 'them') + ' out of the save and adds the money.';

	var renderStatus = message => {
		var warning = identityWarning();
		var staged = message ? null : saleNote();
		var text = message || staged || warning;

		if (text) {
			self.html.invStatus.text(text)
				.toggleClass('inv-status-on', !!message || !!staged)
				.toggleClass('inv-status-warn', !message && !staged && !!warning)
				.show();
			return;
		}

		self.html.invStatus.text('')
			.removeClass('inv-status-on inv-status-warn').hide();
	};

	var draw = message => {
		renderDoll();
		renderCarry();
		renderPacks();
		renderStash();
		renderSellBar();
		renderBrowseTargets();
		renderStatus(message);
		self.html.invApply.prop('disabled', !!self.state.working);
		self.html.inventoryView.toggleClass('view-working', !!self.state.working);
		loadouts.renderButtons();
	};

	var redraw = message => {
		dropped = '';
		draw(message);
	};

	var loadouts = LoadoutDialog.create(self, model, redraw);

	// ---- catalog item browser -----------------------------------------------

	var renderBrowseTargets = () => {
		var select = self.html.invBrowseTarget;
		var chosen = select.val();
		select.empty();

		model.sortedCharacters().forEach(character => {
			select.append($('<option>')
				.val(containerKey(character.guid, character.packComponent))
				.text(model.characterName(character.guid)));
		});

		var player = (inventory().characters || []).filter(c => c.isPlayer)[0];
		if (player) {
			select.append($('<option>')
				.val(containerKey(player.guid, STASH))
				.text('Stash'));
		}

		if (chosen) {
			select.val(chosen);
		}
	};

	var browsePageSize = () => {
		var width = self.html.invBrowseGrid.width() || 0;
		var columns = Math.max(1, Math.floor(width / TILE_SPAN));
		return columns * BROWSE_ROWS;
	};

	var requestBrowse = () => {
		browseLimit = browsePageSize();
		Rpc.call('browseItems', {
			search: self.html.invBrowseSearch.val() || ''
			, filter: browseFilter
			, offset: browseOffset
			, limit: browseLimit
		}, {
			onSuccess: page => {
				browseItems = page.items || [];
				browseTotal = page.total || 0;
				renderBrowse(page.available);
			}
			, onFailure: () => {
				browseItems = [];
				browseTotal = 0;
				renderBrowse(false);
			}
		});
	};

	var scheduleBrowse = UiWidgets.debounce(() => {
		browseOffset = 0;
		requestBrowse();
	}, 250);

	var renderBrowse = available => {
		var grid = self.html.invBrowseGrid.empty();

		if (!available) {
			self.html.invBrowseCount.text('no item catalog installed');
			self.html.invBrowsePage.text('');
			return;
		}

		self.html.invBrowseCount.text(browseTotal + ' items');
		self.html.invBrowsePage.text(browseTotal < 1
			? ''
			: (browseOffset + 1) + '–' + Math.min(browseOffset + browseLimit, browseTotal)
				+ ' of ' + browseTotal);

		self.html.invBrowsePrev.prop('disabled', browseOffset <= 0);
		self.html.invBrowseNext.prop('disabled', browseOffset + browseLimit >= browseTotal);

		browseItems.forEach(item => {
			var tile = tileFor(item, {readOnly: true});
			tile.attr('title', item.displayName + '\nClick to add a copy');
			tile.on('click', () => {
				var result = model.addFromCatalog(self.html.invBrowseTarget.val(), item);
				redraw(result.message);
			});
			grid.append(tile);
		});

		UiWidgets.renderFilterBar(self.html.invBrowseFilters, GameRules.FILTERS, browseFilter, picked => {
			browseFilter = picked;
			browseOffset = 0;
			requestBrowse();
		});
	};

	// ---- interaction --------------------------------------------------------

	var onTileClick = (key, slot, item) => {
		if (sellMode) {
			if (!item) {
				return;
			}
			if (item.quest) {
				redraw(item.displayName + ' is a quest item — the game won’t sell it.');
				return;
			}

			if (forSale[item.guid]) {
				delete forSale[item.guid];
			} else {
				forSale[item.guid] = true;
			}
			redraw();
			return;
		}

		if (!selected) {
			if (item) {
				selected = {key: key, itemGuid: item.guid};
				redraw();
			}
			return;
		}

		if (item && item.guid === selected.itemGuid) {
			selected = null;
			redraw();
			return;
		}

		var held = model.findItem(selected.itemGuid);
		if (!held) {
			selected = null;
			redraw();
			return;
		}

		var target = parseKey(key);
		var outcome;
		if (target.component === EQUIPMENT) {
			outcome = model.dropOnEquipment(held, target.character, slot);
		} else if (target.component === WEAPONS) {
			outcome = model.dropOnWeaponSet(held, target.character, slot);
		} else {
			outcome = model.moveToContainer(held, key, slot);
		}

		if (outcome.ok) {
			selected = null;
		}
		redraw(outcome.message);
	};

	var onTileDoubleClick = item => {
		if (!item) {
			return;
		}

		var located = model.findItem(item.guid);
		if (located && located.equipmentSlot !== undefined) {
			selected = null;
			redraw('Take ' + item.displayName + ' off first to change it.');
			return;
		}

		if (!item.maxStack || item.maxStack <= 1) {
			selected = null;
			redraw(item.displayName + ' doesn’t stack.');
			return;
		}

		selected = null;
		stackTarget = item;
		var cap = model.stackCapFor(item);
		self.html.stackDialogTitle.text(item.displayName);
		self.html.stackAmount.val(item.stackSize);

		if (cap === Infinity) {
			self.html.stackAmount.removeAttr('max');
			self.html.stackHint.text('The stash holds any number — set 0 to remove the item entirely.');
		} else {
			self.html.stackAmount.attr('max', cap);
			self.html.stackHint.text('1 to ' + cap + ' — set 0 to remove the item entirely.');
		}

		self.html.stackIcon.empty();
		var source = iconFor(item);
		if (source) {
			self.html.stackIcon.append($('<img>').attr('src', source));
		}

		self.html.stackDialog.modal('show');
	};

	var applyStack = () => {
		if (!stackTarget) {
			return;
		}

		var amount = parseInt(self.html.stackAmount.val(), 10);
		if (!model.applyStack(stackTarget, amount)) {
			return;
		}

		stackTarget = null;
		self.html.stackDialog.modal('hide');
		redraw();
	};

	// ---- public API ---------------------------------------------------------

	self.buildChanges = () => model.buildChanges();
	self.unapplied = () => model.unapplied();
	self.stagedSale = () => model.stagedSale();
	self.describeChanges = changes => model.describeChanges(changes, appliedLabel);
	self.everything = () => model.everything();
	self.setStatus = message => self.html.invStatus.text(message).show();

	self.saveLoadout = () => loadouts.saveLoadout();
	self.readLoadout = () => loadouts.readLoadout();
	self.showLoadout = plan => loadouts.showLoadout(plan);
	self.putLoadout = () => loadouts.putLoadout();

	self.reset = () => {
		model.reset();
		selected = null;
		sellMode = false;
		forSale = {};
		dropped = '';
	};

	self.reveal = guid => {
		var tile = () => self.html.inventoryView.find('.inv-tile[data-guid="' + guid + '"]');
		var mark = revealed = {guid: guid, until: Date.now() + 2600};
		self.html.inventoryView.find('.inv-tile-found').removeClass('inv-tile-found');

		if (tile().length < 1) {
			stashFilter = 0;
			self.html.invStashSearch.val('');
		}

		redraw();
		var found = tile().first();
		if (found.length < 1) {
			revealed = null;
			return false;
		}

		var box = found.get(0).getBoundingClientRect();
		if (box.top < 60 || box.bottom > window.innerHeight) {
			window.scrollBy(0, box.top - window.innerHeight / 2);
		}

		setTimeout(() => {
			if (revealed === mark) {
				revealed = null;
				self.html.inventoryView.find('.inv-tile-found').removeClass('inv-tile-found');
			}
		}, 2600);

		return true;
	};

	self.init = () => {
		self.html.invApply.click(() => self.apply());
		self.html.invSaveLoadout.click(() => self.saveLoadout());
		self.html.invPutLoadout.click(() => self.readLoadout());
		self.html.loadoutConfirm.click(() => self.putLoadout());
		self.html.invRevert.click(() => {
			model.buildWorkingCopy();
			selected = null;
			redraw('Reverted to the save’s current contents.');
		});

		self.html.invSellMode.click(() => {
			sellMode = !sellMode;
			selected = null;
			forSale = {};
			redraw(sellMode ? 'Click items in the packs or the stash to sell them.' : '');
		});

		self.html.invSellJunk.click(() => {
			forSale = {};
			model.eachSellable(item => { if (GameRules.isJunk(item)) forSale[item.guid] = true; });
			redraw();
		});

		self.html.invSellAll.click(() => {
			forSale = {};
			model.eachSellable(item => {
				if (!item.quest && (item.sellValue || 0) > 0) forSale[item.guid] = true;
			});
			redraw();
		});

		self.html.invSellNone.click(() => {
			forSale = {};
			redraw();
		});

		self.html.invSellConfirm.click(() => {
			var outcome = model.sell(forSale);
			if (outcome.ok) {
				forSale = {};
				sellMode = false;
			}
			redraw(outcome.message);
		});

		self.html.invTidy.click(() => {
			var merged = model.tidyStacks();
			redraw(merged > 0
				? 'Merged ' + merged + ' item(s) into fewer stacks.'
				: 'Nothing to merge — every stack is already whole.');
		});

		self.html.stackAccept.click(applyStack);
		self.html.stackCancel.click(() => { stackTarget = null; });
		self.html.invStashSearch.keyup(() => renderStash());
		self.html.invBrowseSearch.keyup(scheduleBrowse);
		self.html.invBrowsePrev.click(() => {
			browseOffset = Math.max(0, browseOffset - browseLimit);
			requestBrowse();
		});
		self.html.invBrowseNext.click(() => {
			browseOffset += browseLimit;
			requestBrowse();
		});

		var onResize = UiWidgets.debounce(() => {
			if (self.html.inventoryView.is(':visible') && browsePageSize() !== browseLimit) {
				browseOffset = 0;
				requestBrowse();
			}
		}, 200);
		$(window).resize(onResize);

		$(document).keyup(event => {
			if (event.which === 27 && selected) {
				selected = null;
				redraw();
			}
		});
	};

	self.render = newState => {
		self.state = $.extend({}, defaultState, newState);

		if (!self.state.enabled) {
			self.reset();
			return;
		}

		if (!model.hasWorkingCopy() || model.partyFingerprint() !== model.builtFor) {
			var lost = model.hasWorkingCopy() && model.unapplied();
			model.buildWorkingCopy();
			selected = null;
			if (lost) {
				dropped = 'The party changed, so the changes staged here were dropped.';
			}
		}

		if (!self.html.inventoryView.is(':visible')) {
			return;
		}

		if (!self.state.character) {
			var player = (inventory().characters || []).filter(c => c.isPlayer)[0];
			if (player) {
				self.state.character = player.guid;
			}
		}

		draw(dropped || undefined);

		if (browseTotal < 1 && browseItems.length < 1) {
			requestBrowse();
		}
	};
};

InventoryEditor.prototype.apply = function () {
	var self = this;
	var changes = self.buildChanges();
	var sale = self.stagedSale();

	if (changes.length < 1) {
		self.setStatus('No inventory changes to apply.');
		return;
	}

	var label = self.describeChanges(changes);

	SaveMutation.apply({
		handler: 'updateInventory'
		, payload: {changes: changes}
		, label: label
		, extra: {credit: sale.total}
		, fullRender: true
		, renderState: {
			activeCharacter: Eternity.SavedGame.state.activeCharacter
			, view: Eternity.SavedGame.views.INVENTORY
		}
		, onStart: () => {
			self.transition({working: true, character: self.state.character});
			self.setStatus('Applying ' + changes.length + ' change(s)…');
		}
		, beforeAdopt: () => {
			if (sale.total > 0) {
				var data = Eternity.SavedGame.state.saveData;
				data.currency = (Number(data.currency) || 0) + sale.total;
			}
		}
		, onReset: () => {
			self.reset();
			self.state.working = false;
		}
		, onApplied: () => {
			self.setStatus((sale.units > 0 ? 'Inventory updated: sold ' + sale.words + '.'
				: 'Inventory updated.') + ' Save to write it to a file.');
		}
		, onFailure: (code, message) => {
			self.transition({working: false, character: self.state.character});
			self.setStatus('Inventory update failed: ' + message);
		}
	});
};

$.extend(InventoryEditor.prototype, Renderer.prototype);
