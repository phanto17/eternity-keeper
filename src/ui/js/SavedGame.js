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

// Orchestrates the open-save shell: active view & character selection,
// sidebar collapse, scalar stat/global updates, SaveMerge adoption, and
// companion resurrection. Heavy rendering lives in CharacterSheet,
// IdentityPanel, VariableTable, and ValidationStrip.
var SavedGame = function () {
	var self = this;

	var disabledForCompanions = [
		'BaseMight', 'BaseConstitution', 'BaseDexterity', 'BaseIntellect', 'BasePerception'
		, 'BaseResolve'];

	var importantStats = [
		'Experience', 'Level', 'RemainingSkillPoints'
		, 'AthleticsSkill', 'LoreSkill', 'MechanicsSkill', 'StealthSkill'
		, 'SurvivalSkill', 'CraftingSkill'
		, 'MaxHealth', 'MaxStamina'
		, 'BaseMight', 'BaseConstitution', 'BaseDexterity', 'BasePerception'
		, 'BaseIntellect', 'BaseResolve'
		, 'BaseDeflection', 'BaseFortitude', 'BaseReflexes', 'BaseWill'];

	self.views = Object.freeze({
		ATTR: 0, RAW: 1, GLOBALS: 2, CONSOLE: 3, INVENTORY: 4, ABILITIES: 5
		, STRONGHOLD: 6, GRIMOIRE: 7, VENDORS: 8});

	var defaultState = {
		saveData: {}
		, info: {}
		, activeCharacter: false
		, view: self.views.ATTR
	};

	self.state = $.extend({}, defaultState);
	self.html = {};
	self.renderReason = 'full';

	self.refreshName = character => {
		CharacterSheet.refreshName(self.html.characterList, character);
	};

	self.refreshSheet = () => {
		IdentityPanel.refreshSheet();
	};

	var bindViewMenus = () => {
		self.html.menuCharacterAttributes.off().click(self.switchView.bind(self, self.views.ATTR));
		self.html.menuCharacterRaw.off().click(self.switchView.bind(self, self.views.RAW));
		self.html.menuEditGlobals.off().click(self.switchView.bind(self, self.views.GLOBALS));
		self.html.menuOpenConsole.off().click(self.switchView.bind(self, self.views.CONSOLE));
		Eternity.InventoryEditor.html.menuInventoryEditor.off().click(
			self.switchView.bind(self, self.views.INVENTORY));
		Eternity.AbilityEditor.html.menuCharacterAbilities.off().click(
			self.switchView.bind(self, self.views.ABILITIES));
		Eternity.StrongholdEditor.html.menuStrongholdEditor.off().click(
			self.switchView.bind(self, self.views.STRONGHOLD));
		Eternity.GrimoireEditor.html.menuGrimoireEditor.off().click(
			self.switchView.bind(self, self.views.GRIMOIRE));
		Eternity.VendorEditor.html.menuVendorEditor.off().click(
			self.switchView.bind(self, self.views.VENDORS));
	};

	var populateCharacter = data => {
		var isLocked = stat => data.isCompanion && disabledForCompanions.indexOf(stat) > -1;
		var onUpdate = self.update.bind(self);

		var sorted = VariableTable.populateRaw(
			self.html.rawTable, data.stats, importantStats, isLocked, onUpdate);
		CharacterSheet.populatePortraitAndStats(
			self.html.character, data, sorted, isLocked, onUpdate
			, self.resurrect.bind(self)
			, guid => Eternity.PortraitPicker.open(guid));
		CharacterSheet.populateSkills(self.html, data, self.refreshSheet);
		IdentityPanel.render(self.html, self.state.saveData, data);
	};

	var showAnimatedView = (viewEl, navId) => {
		$('.navbar-nav > li').removeClass('ek-nav-active');
		if (navId) {
			$('#' + navId).addClass('ek-nav-active');
		}

		var animClass = self.charSwitching ? 'ek-char-switch' : 'ek-view-enter';
		viewEl.removeClass('ek-view-enter ek-char-switch').show().addClass(animClass);
	};

	var showActiveView = () => {
		$('.view').hide();
		switch (self.state.view) {
			case self.views.RAW:
				showAnimatedView(self.html.rawTable, 'menuCharacter');
				VariableTable.filter(self.html.searchRaw, self.html.rawTable);
				break;

			case self.views.GLOBALS:
				showAnimatedView(self.html.globalsTable, 'menuGlobals');
				VariableTable.filter(self.html.searchGlobals, self.html.globalsTable);
				break;

			case self.views.CONSOLE:
				showAnimatedView(Eternity.ConsoleTab.html.consoleView, 'menuConsole');
				Eternity.ConsoleTab.transition({enabled: true});
				break;

			case self.views.INVENTORY:
				showAnimatedView(Eternity.InventoryEditor.html.inventoryView, 'menuInventory');
				Eternity.InventoryEditor.transition({
					enabled: true, character: self.state.activeCharacter});
				break;

			case self.views.ABILITIES:
				showAnimatedView(Eternity.AbilityEditor.html.abilitiesView, 'menuCharacter');
				Eternity.AbilityEditor.transition({
					enabled: true, character: self.state.activeCharacter});
				break;

			case self.views.STRONGHOLD:
				showAnimatedView(Eternity.StrongholdEditor.html.strongholdView, 'menuStronghold');
				Eternity.StrongholdEditor.transition({enabled: true});
				break;

			case self.views.GRIMOIRE:
				showAnimatedView(Eternity.GrimoireEditor.html.grimoireView, 'menuGrimoire');
				Eternity.GrimoireEditor.transition({enabled: true});
				break;

			case self.views.VENDORS:
				showAnimatedView(Eternity.VendorEditor.html.vendorsView, 'menuVendors');
				Eternity.VendorEditor.transition({enabled: true, visible: true});
				break;

			default:
				showAnimatedView(self.html.character, 'menuCharacter');
		}
	};

	self.init = () => {
		var applySidebar = collapsed => {
			$('body').toggleClass('sidebar-collapsed', collapsed);
			self.html.sidebarToggle
				.attr('title', collapsed ? 'Show the character list' : 'Hide the character list')
				.find('i')
				.attr('class', collapsed ? 'fa fa-chevron-right' : 'fa fa-chevron-left');
		};

		var collapsed = false;
		try {
			collapsed = localStorage.getItem('ekSidebar') === 'collapsed';
		} catch (e) {}

		applySidebar(collapsed);
		self.html.sidebarToggle.click(() => {
			collapsed = !collapsed;
			applySidebar(collapsed);
			try {
				localStorage.setItem('ekSidebar', collapsed ? 'collapsed' : 'open');
			} catch (e) {}
		});

		self.html.searchRaw.keyup(() => VariableTable.filter(self.html.searchRaw, self.html.rawTable));
		self.html.searchGlobals.keyup(
			() => VariableTable.filter(self.html.searchGlobals, self.html.globalsTable));
	};

	self.render = newState => {
		var reason = self.renderReason || 'full';
		self.renderReason = 'full';
		self.state = $.extend({}, defaultState, newState);

		var characters = self.state.saveData.characters || [];
		if (!self.state.activeCharacter
			|| !characters.some(c => c.GUID == self.state.activeCharacter)) {

			var main = characters.filter(c => c.isMainCharacter)[0] || characters[0];
			self.state.activeCharacter = main ? main.GUID : false;
		}

		var enteringSaveView = !Eternity.state.saveView;
		if (enteringSaveView) {
			Eternity.render({saveView: true});
			bindViewMenus();
		}

		if (enteringSaveView || reason === 'full') {
			Eternity.Modifications.html.newSaveName.val(
				Eternity.Modifications.suggestSaveName(self.state.info));
			$('#characterQuickFilter').val('');
			Eternity.CurrencyEditor.render({enabled: true, amount: self.state.saveData.currency});
			CharacterSheet.populateCharacterList(
				self.html.characterList, characters
				, guid => self.switchCharacter(guid)
				, guid => {
					self.switchCharacter(guid);
					self.switchView(self.views.INVENTORY);
				});
			VariableTable.populateGlobals(
				self.html.globalsTable, self.state.saveData.globals, self.update.bind(self));
			ValidationStrip.render(self.html, self.state.saveData.validation);
			Eternity.PanelChanges.transition({enabled: true});
		}

		var current = characters.filter(c => c.GUID == self.state.activeCharacter);

		if (enteringSaveView || reason === 'full' || reason === 'character') {
			CharacterSheet.markActiveCharacter(self.html.characterList, self.state.activeCharacter);
			if (current.length > 0) {
				populateCharacter(current[0]);
			}

			if (reason === 'character' && Eternity.PanelChanges) {
				Eternity.PanelChanges.refresh();
			}
		} else if (reason === 'view') {
			// Scalar edits made in place on Console, Raw, Character, or dialogs
			// mutate saveData directly, so re-entering a scalar view reads fresh
			// values without re-running the full saveView/sidebar cascade.
			if ((self.state.view === self.views.ATTR || self.state.view === self.views.RAW)
				&& current.length > 0) {

				populateCharacter(current[0]);
			} else if (self.state.view === self.views.GLOBALS) {
				VariableTable.populateGlobals(
					self.html.globalsTable, self.state.saveData.globals, self.update.bind(self));
			}
		}

		showActiveView();
	};
};

SavedGame.prototype.open = function (saveData, info) {
	var self = this;
	self.serverCopy = SaveMerge.snapshot(saveData);
	Eternity.EditHistory.opened(saveData);
	self.render({saveData: saveData, info: info});
};

SavedGame.prototype.written = function () {
	var self = this;
	self.serverCopy = SaveMerge.snapshot(self.state.saveData);
	Eternity.EditHistory.opened(self.state.saveData);
};

SavedGame.prototype.adopt = function (theirs, label, extra) {
	var self = this;
	var onDisk = SaveMerge.snapshot(theirs);
	var merged = SaveMerge.merge(self.serverCopy, self.state.saveData, theirs);
	self.serverCopy = onDisk;

	if (theirs.historyStep) {
		Eternity.EditHistory.applied(theirs.historyStep, label, merged, extra);
	}

	return merged;
};

SavedGame.prototype.switchCharacter = function (guid) {
	var self = this;
	self.charSwitching = true;
	self.renderReason = 'character';
	try {
		self.transition({activeCharacter: guid});
	} finally {
		self.charSwitching = false;
	}
};

SavedGame.prototype.switchView = function (view) {
	var self = this;
	self.renderReason = 'view';
	self.transition({view: view});
};

SavedGame.prototype.resurrect = function (guid) {
	var self = this;
	var name = (SaveScope.characterByGuid(self.state.saveData, guid) || {}).name || 'a companion';
	var button = self.html.character.find('.resurrect-btn');

	SaveMutation.apply({
		handler: 'resurrectCharacter'
		, requireNoDrafts: true
		, rejectErrorField: true
		, payload: {companion: guid.replace(/^dead:/, '')}
		, label: 'Resurrect ' + name
		, fullRender: true
		, renderState: {view: self.state.view}
		, onStart: () => {
			button.prop('disabled', true)
				.html('<i class="fa fa-spinner fa-pulse"></i> Resurrecting&hellip;');
		}
		, onFailure: (errno, message) => {
			button.prop('disabled', false).html('<i>&#10094;</i> Resurrect <i>&#10095;</i>');
			Eternity.GenericError.render({msg: message});
		}
	});
};

SavedGame.prototype.update = function (e) {
	var self = this;
	var element = $(e.currentTarget);
	var isCol = element.prop('nodeName') === 'TD';
	var isDropdown = element.prop('nodeName') === 'SELECT';
	var value = isCol ? element.text() : element.val();
	var key = isDropdown ? element.parent().data('fullkey') : element.data('fullkey');

	if (key === null || key === undefined || key.length < 1) {
		return;
	}

	if (key.indexOf('.') < 0) {
		var character = SaveScope.characterByGuid(self.state.saveData, self.state.activeCharacter);
		if (!character || !character.stats || !character.stats[key]) {
			return;
		}
		character.stats[key].value = value;
		self.refreshSheet();
		if (key === 'OverrideName') {
			self.refreshName(character);
		}
	} else {
		var ex = key.split('.');
		var objKey = ex[0];
		var compKey = ex[1];
		var varKey = ex.slice(2).join('.');
		var globals = self.state.saveData.globals;
		if (!globals || !globals[objKey] || !globals[objKey][compKey]
			|| !globals[objKey][compKey][varKey]) {

			return;
		}
		globals[objKey][compKey][varKey].value = value;
	}

	Eternity.Modifications.transition({modifications: true});
};

$.extend(SavedGame.prototype, Renderer.prototype);
