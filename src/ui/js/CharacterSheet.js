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

// Renders the character sidebar list, portrait/attributes box, and skills grid
// for SavedGame.
var CharacterSheet = (function () {
	var listedName = character => {
		var typed = character.stats && character.stats.OverrideName
			? $.trim(String(character.stats.OverrideName.value || '')) : '';
		return typed || character.name;
	};

	var refreshName = (listEl, character) => {
		listEl.find('li')
			.filter((i, li) => $(li).data('guid') === character.GUID)
			.find('.character-name').text(listedName(character));
	};

	var populateCharacterList = (container, characters, onSelect, onOpenInventory) => {
		var sorted = (characters || []).slice().sort((a, b) => {
			if (!!a.isMainCharacter !== !!b.isMainCharacter) {
				return a.isMainCharacter ? -1 : 1;
			}

			return a.name.localeCompare(b.name);
		});

		container.empty().append(
			sorted.map(character => {
				var row = $('<li>')
					.data('guid', character.GUID)
					.append($('<i>').addClass(
						character.isMainCharacter
							? 'fa fa-star main-character-star'
							: 'fa fa-heartbeat'))
					.append(document.createTextNode(' '))
					.append($('<span>').addClass('character-name').text(listedName(character)))
					.addClass(character.isDead ? 'dead' : '')
					.click(() => onSelect(character.GUID));

				if (!character.isDead) {
					row.append($('<i>')
						.addClass('fa fa-briefcase character-inventory')
						.attr('title', 'Open ' + character.name + "'s inventory")
						.click(event => {
							event.stopPropagation();
							onOpenInventory(character.GUID);
						}));
				}

				return row;
			}));
	};

	var markActiveCharacter = (container, activeGuid) => {
		container.find('li')
			.removeClass('active')
			.filter((i, li) => $(li).data('guid') === activeGuid)
			.addClass('active');
	};

	var populateSkills = (html, data, onSheetChange) => {
		var grid = html.skillsGrid.empty();
		var available = GameRules.SKILLS.filter(skill => data.stats[skill.stat] !== undefined);

		if (available.length < 1) {
			html.skillsNote.text('This character has no skill data.');
			html.remainingSkillPoints.val('').prop('disabled', true);
			return;
		}

		var remaining = data.stats.RemainingSkillPoints;
		html.remainingSkillPoints
			.prop('disabled', remaining === undefined)
			.val(remaining === undefined ? '' : remaining.value)
			.off()
			.on('change keyup', function () {
				var value = parseInt($(this).val(), 10);
				if (!isNaN(value) && value >= 0 && remaining !== undefined) {
					remaining.value = value;
					Eternity.Modifications.transition({modifications: true});
				}
			});

		available.forEach(skill => {
			var entry = data.stats[skill.stat];
			var points = parseInt(entry.value, 10) || 0;
			var rank = GameRules.rankForPoints(points);

			var readout = $('<span>').addClass('skill-points');
			var input = $('<input>')
				.attr({type: 'number', min: 0, max: GameRules.MAX_SKILL_RANK})
				.addClass('form-control skill-rank')
				.val(rank);

			var describe = (currentRank, currentPoints) => {
				var spare = currentPoints - GameRules.pointsForRank(currentRank);
				readout.text(currentPoints + ' pts'
					+ (spare > 0 ? ' (' + spare + ' spare)' : ''));
			};

			describe(rank, points);

			input.on('change keyup', function () {
				var wanted = parseInt($(this).val(), 10);
				if (isNaN(wanted) || wanted < 0 || wanted > GameRules.MAX_SKILL_RANK) {
					return;
				}

				entry.value = GameRules.pointsForRank(wanted);
				describe(wanted, entry.value);
				onSheetChange();
				Eternity.Modifications.transition({modifications: true});
			});

			grid.append($('<div>').addClass('skill-row')
				.append($('<label>').addClass('skill-name').text(skill.label))
				.append(input)
				.append(readout));
		});

		html.skillsNote.text(
			'Rank 0–' + GameRules.MAX_SKILL_RANK + '. Rank N costs '
			+ 'N(N+1)/2 points; the game shows the rank, the save stores points.');
	};

	var populatePortraitAndStats = (
		container, data, sortedStats, isLocked, onUpdate, onResurrect, onChangePortrait) => {

		var portrait = container.find('.portrait')
			.empty()
			.css('background-image', 'url(data:image/png;base64,' + data.portrait + ')')
			.css('background-repeat', 'no-repeat')
			.html(data.isDead ? '<div>DEAD</div>' : '');

		if (data.resurrectable) {
			portrait.append(
				$('<button type="button">')
					.addClass('pm-btn pm-btn-dialog resurrect-btn')
					.html('<i>&#10094;</i> Resurrect <i>&#10095;</i>')
					.click(() => onResurrect(data.GUID)));
		} else if (data.portraitPaths) {
			portrait.append(
				$('<button type="button">')
					.addClass('pm-btn pm-btn-dialog portrait-btn')
					.html('<i>&#10094;</i> Change portrait <i>&#10095;</i>')
					.click(() => onChangePortrait(data.GUID)));
		}

		container.find('.stats input')
			.val('')
			.prop('disabled', !!data.resurrectable);

		sortedStats.forEach(tuple => {
			var stat = tuple[0];
			var value = tuple[1];
			container.find('.stats')
				.find('input[data-fullkey="' + stat + '"]')
				.val(value.value.toString())
				.prop('disabled', isLocked(stat));
		});

		container.find('.stats')
			.find('input')
			.off('change keyup')
			.change(onUpdate)
			.keyup(onUpdate);
	};

	return {
		listedName: listedName
		, refreshName: refreshName
		, populateCharacterList: populateCharacterList
		, markActiveCharacter: markActiveCharacter
		, populateSkills: populateSkills
		, populatePortraitAndStats: populatePortraitAndStats
	};
})();
