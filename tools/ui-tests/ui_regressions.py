# Regressions pinned by the Slice 1 audit:
#  - switching characters/views does not stack .stats input listeners
#  - every <form> prevents Enter-key page reload
#  - dismissing saveChangesDialog clears switching/closing flags
#  - ExportCharacter filters out synthetic dead (resurrectable) companions
#  - Stronghold staging does not arm Save before Apply, and updates turn header
#  - PortraitPicker.choose() records paths + image atomically for Undo
#  - Grimoire Apply skips untouched viewed books
#  - Light mode sort-label contrast rule matches
import json, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from harness import Page, check, summary, boot, open_save

SAVE = "0945952c89c640e4a18cdb293e3946b4 32111932 CaedNua.savegame"

page = Page()
boot(page)
E = page.eval

# 1. Every <form> prevents Enter-key submission/reload.
unprotected = E("""$('form').filter(function(){
  return ($(this).attr('onsubmit') || '').indexOf('return false') < 0;
}).length""")
check("every <form> has onsubmit='return false;'", unprotected == 0, unprotected)

# 2. Light mode sort-label contrast (broken double body.theme-light selector).
E("$('body').addClass('theme-light')")
time.sleep(0.3)
sort_color = E("getComputedStyle($('.ek-save-sort-wrap label')[0]).color")
E("$('body').removeClass('theme-light')")
check("light mode sort label uses dark parchment text",
      sort_color == "rgb(74, 47, 20)", sort_color)

open_save(page, SAVE)

# 3. Switching characters/views must not stack duplicate change/keyup listeners.
for _ in range(4):
    E("Eternity.SavedGame.switchView(Eternity.SavedGame.views.RAW)")
    time.sleep(0.4)
    E("Eternity.SavedGame.switchView(Eternity.SavedGame.views.ATTR)")
    time.sleep(0.4)

counts = E("""(function(){
  var inp = $('#character .stats input')[0];
  var ev = $._data(inp, 'events') || {};
  return {change: (ev.change || []).length, keyup: (ev.keyup || []).length};
})()""")
check("character stat inputs keep single change/keyup listeners",
      counts["change"] == 1 and counts["keyup"] == 1, counts)

# 4. ExportCharacter excludes synthetic dead (resurrectable) companions.
dead_count = E("""(Eternity.SavedGame.state.saveData.characters || [])
  .filter(function(c){ return !!c.resurrectable; }).length""")
E("Eternity.ExportCharacter.openDialog()")
time.sleep(0.5)
exported_dead = E("""$('#exportCharacterDialog .multi-selector li').filter(function(){
  return String($(this).data('guid')).indexOf('dead:') === 0;
}).length""")
E("$('#exportCharacterDialog').modal('hide')")
time.sleep(0.5)
check("ExportCharacter excludes dead resurrectable entries",
      dead_count > 0 and exported_dead == 0,
      "dead_in_save=%s, in_export=%s" % (dead_count, exported_dead))

# 5. Stronghold staging does not arm Save before Apply, and turn header tracks staged turn.
E("Eternity.SavedGame.switchView(Eternity.SavedGame.views.STRONGHOLD)")
time.sleep(1.5)
save_before = E("$('#saveButton').prop('disabled')")
turn_before = E("$('#shTurn').text()")
E("""(function(){
  var i = $('#shNumbers .sh-number').filter(function(){
    return $(this).find('label').text() === 'Current turn';
  }).find('input');
  i.val(parseInt(i.val() || '0', 10) + 5).trigger('change');
})()""")
time.sleep(0.4)
save_while_staged = E("$('#saveButton').prop('disabled')")
turn_while_staged = E("$('#shTurn').text()")
E("$('#shRevert').click()")
time.sleep(0.4)
check("Stronghold staging leaves Save disabled before Apply",
      save_before and save_while_staged,
      "before=%s staged=%s" % (save_before, save_while_staged))
check("Stronghold header reflects staged Current turn",
      turn_while_staged != turn_before,
      "before=%r staged=%r" % (turn_before, turn_while_staged))

# 6. Dismissing saveChangesDialog clears switching/closing flags.
E("Eternity.Modifications.transition({modifications: true})")
time.sleep(0.3)
E("Eternity.Modifications.switchPrompt()")
time.sleep(0.5)
E("$('#saveChangesDialog').modal('hide')")
time.sleep(0.6)
flags = E("({switching: Eternity.Modifications.state.switching, closing: Eternity.Modifications.state.closing})")
check("dismissing saveChangesDialog clears switching/closing flags",
      not flags["switching"] and not flags["closing"], flags)

# 7. PortraitPicker.choose records portraitPaths + portrait atomically so Undo restores both.
E("Eternity.SavedGame.switchView(Eternity.SavedGame.views.ATTR)")
time.sleep(1.0)
before_face = E("""(function(){
  var c = Eternity.SavedGame.state.saveData.characters.filter(function(x){
    return x.GUID === Eternity.SavedGame.state.activeCharacter;
  })[0];
  return {portrait: c.portrait, large: c.portraitPaths.m_textureLargePath.value};
})()""")
E("$('.character .portrait .portrait-btn').click()")
page.wait_for("$('#portraitGrid .ptr-tile').length > 0", 60, "portrait picker")
E("$('#portraitSearch').val('aloth').trigger('keyup')")
time.sleep(1.0)
E("$('#portraitGrid .ptr-tile').first().click()")
page.wait_for("!$('#portraitDialog').is(':visible')", 60, "portrait picker close")
time.sleep(0.5)
after_pick = E("""(function(){
  var c = Eternity.SavedGame.state.saveData.characters.filter(function(x){
    return x.GUID === Eternity.SavedGame.state.activeCharacter;
  })[0];
  return {portrait: c.portrait, large: c.portraitPaths.m_textureLargePath.value};
})()""")
E("Eternity.EditHistory.undo()")
time.sleep(0.6)
after_undo = E("""(function(){
  var c = Eternity.SavedGame.state.saveData.characters.filter(function(x){
    return x.GUID === Eternity.SavedGame.state.activeCharacter;
  })[0];
  return {portrait: c.portrait, large: c.portraitPaths.m_textureLargePath.value};
})()""")
check("PortraitPicker undo restores both portraitPaths and portrait image",
      after_pick["large"] != before_face["large"]
      and after_pick["portrait"] != before_face["portrait"]
      and after_undo["large"] == before_face["large"]
      and after_undo["portrait"] == before_face["portrait"],
      "picked_changed=%s undo_path=%s undo_img=%s" % (
          after_pick["portrait"] != before_face["portrait"],
          after_undo["large"] == before_face["large"],
          after_undo["portrait"] == before_face["portrait"]))

# 8. Grimoire viewing untouched books does not mark them for Apply (Undo says "1 book", not "32 books").
E("Eternity.SavedGame.switchView(Eternity.SavedGame.views.GRIMOIRE)")
time.sleep(1.5)
book_count = E("$('#grmList .grm-book').length")
if book_count >= 2:
    E("$('#grmList .grm-book').eq(1).click()")
    time.sleep(0.4)
    E("$('#grmList .grm-book').eq(0).click()")
    time.sleep(0.4)
    E("$('#grmChapters .grm-spell-remove').first().click()")
    time.sleep(0.3)
    E("$('#grmApply').click()")
    page.wait_for("!Eternity.GrimoireEditor.state.working && /updated/i.test($('#grmStatus').text())",
                  120, "grimoire Apply")
    label = E("$('#undoButton').attr('title') || ''")
    E("Eternity.EditHistory.undo()")
    page.wait_for("!Eternity.EditHistory.state.working", 60, "grimoire undo")
    check("Grimoire Apply counts only the 1 edited book (not all viewed books)",
          "1 book changed" in label, "books=%s undo_title=%r" % (book_count, label))

sys.exit(summary(page))
