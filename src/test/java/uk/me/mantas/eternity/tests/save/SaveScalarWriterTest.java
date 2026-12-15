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

package uk.me.mantas.eternity.tests.save;

import org.junit.Test;
import uk.me.mantas.eternity.game.CurrencyValue;
import uk.me.mantas.eternity.save.SaveScalarWriter;
import uk.me.mantas.eternity.save.SaveWriteCommand;
import uk.me.mantas.eternity.save.SaveWriteCommand.CharacterUpdate;
import uk.me.mantas.eternity.save.model.ComponentBuilder;
import uk.me.mantas.eternity.save.model.SaveModel;
import uk.me.mantas.eternity.save.model.SaveObject;
import uk.me.mantas.eternity.serializer.TypePair;
import uk.me.mantas.eternity.serializer.WriteRefusedException;
import uk.me.mantas.eternity.serializer.properties.ComplexProperty;
import uk.me.mantas.eternity.serializer.properties.DictionaryProperty;
import uk.me.mantas.eternity.serializer.properties.Property;
import uk.me.mantas.eternity.serializer.properties.SimpleProperty;
import uk.me.mantas.eternity.tests.TestHarness;

import java.util.AbstractMap.SimpleEntry;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.*;

/**
 * Pure in-memory unit tests for {@link SaveScalarWriter} (zero disk I/O or
 * Settings dependencies).
 */
public class SaveScalarWriterTest extends TestHarness {
	private static SimpleProperty simple (final String name, final Object value) {
		final SimpleProperty prop = new SimpleProperty(name, new TypePair(value.getClass(), null));
		prop.value = value;
		prop.obj = value;
		return prop;
	}

	@Test
	public void appliesCharacterCurrencySuppliesAndGlobalsInMemory () throws Exception {
		final UUID playerId = UUID.randomUUID();
		final UUID globalId = UUID.randomUUID();

		final ComplexProperty currency =
			new ComplexProperty(null, new TypePair(CurrencyValue.class, null));
		currency.properties.add(simple("v", 125.0f));

		final SaveObject player = SaveObject.builder("Player_Elwyn(Clone)_0", playerId, "")
			.component(ComponentBuilder.of("CharacterStats")
				.integer("BaseMight", 12)
				.text("OverrideName", "Elwyn")
				.build())
			.component(ComponentBuilder.of("Portrait")
				.text("m_textureLargePath", "old_lg.png")
				.build())
			.component(ComponentBuilder.of("Health")
				.bool("m_needs_current_values", false)
				.build())
			.component(ComponentBuilder.of("PlayerInventory")
				.raw("currencyTotalValue", currency)
				.integer("campingSupplies", 2)
				.build())
			.build();

		final DictionaryProperty mData =
			new DictionaryProperty(null, new TypePair(Hashtable.class, null));
		mData.items.add(new SimpleEntry<>(simple(null, "b_quest_flag"), simple(null, 0)));

		final SaveObject global = SaveObject.builder("InGameGlobal(Clone)", globalId, "")
			.component(ComponentBuilder.of("GlobalVariables")
				.raw("m_data", mData)
				.build())
			.component(ComponentBuilder.of("AchievementTracker")
				.bool("m_disableAchievements", true)
				.build())
			.build();

		final SaveModel model = SaveModel.of(Arrays.asList(player.property(), global.property()));

		final Map<String, String> stats = new HashMap<>();
		stats.put("BaseMight", "18");
		stats.put("OverrideName", "Watcher");
		final Map<String, String> portraits = Collections.singletonMap("m_textureLargePath", "new_lg.png");
		final Map<String, String> health = Collections.singletonMap("m_needs_current_values", "true");

		final Map<String, CharacterUpdate> chars = Collections.singletonMap(
			playerId.toString(), new CharacterUpdate(stats, portraits, health));

		final Map<String, Map<String, String>> globalComponents = new HashMap<>();
		globalComponents.put("GlobalVariables", Collections.singletonMap("b_quest_flag", "1"));
		globalComponents.put("AchievementTracker", Collections.singletonMap("m_disableAchievements", "false"));
		final Map<String, Map<String, Map<String, String>>> globals =
			Collections.singletonMap("InGameGlobal", globalComponents);

		final SaveWriteCommand command = new SaveWriteCommand(
			false, "Test", "", 999.5, 4, chars, globals);

		SaveScalarWriter.apply(model, command);

		assertEquals(Integer.valueOf(18)
			, player.component("CharacterStats").flatMap(c -> c.getInt("BaseMight")).get());
		assertEquals("Watcher"
			, player.component("CharacterStats").flatMap(c -> c.getString("OverrideName")).get());
		assertEquals("new_lg.png"
			, player.component("Portrait").flatMap(c -> c.getString("m_textureLargePath")).get());
		assertEquals(Boolean.TRUE
			, player.component("Health").flatMap(c -> c.getBoolean("m_needs_current_values")).get());
		assertEquals(999.5f
			, player.component("PlayerInventory").flatMap(c -> c.currencyValue("currencyTotalValue")).get(), 0.01f);
		assertEquals(Integer.valueOf(4)
			, player.component("PlayerInventory").flatMap(c -> c.getInt("campingSupplies")).get());
		assertEquals(Boolean.FALSE
			, global.component("AchievementTracker").flatMap(c -> c.getBoolean("m_disableAchievements")).get());
		assertEquals(1, ((SimpleProperty) mData.items.get(0).getValue()).value);
	}

	@Test
	public void mainCharacterNameReturnsNonBlankOverrideOnly () {
		final SaveObject named = SaveObject.builder("Player_Fallback(Clone)_0", UUID.randomUUID(), "")
			.component(ComponentBuilder.of("CharacterStats")
				.text("OverrideName", "Custom Watcher")
				.build())
			.build();
		assertEquals(Optional.of("Custom Watcher")
			, SaveScalarWriter.mainCharacterName(Collections.singletonList(named.property())));

		final SaveObject blankOverride = SaveObject.builder("Player_Aloth_Jr(Clone)_0", UUID.randomUUID(), "")
			.component(ComponentBuilder.of("CharacterStats")
				.text("OverrideName", "   ")
				.build())
			.build();
		assertEquals(Optional.empty()
			, SaveScalarWriter.mainCharacterName(Collections.singletonList(blankOverride.property())));
	}

	@Test
	public void unconvertibleValueThrowsWriteRefusedAndLeavesOriginalUntouched () {
		final SimpleProperty prop = simple("BaseMight", 14);
		try {
			SaveScalarWriter.updateValue(prop, "not-a-number");
			fail("expected WriteRefusedException for non-numeric integer value");
		} catch (final WriteRefusedException expected) {
			assertEquals(14, prop.value);
			assertEquals(14, prop.obj);
		}
	}
}
