// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — Continue Along Last Note, Show Last Takes
package sao.notegen;

import bml.actions.ActionProvider;
import bml.actions.Actions;
import bml.actions.Menu;
import java.util.function.Consumer;

/** Continue Notes, what the block's Generate button does; Continue Along Last Note, the same with the guide on; and Show Last
 *  Takes: from the notes' right-click menu, a shortcut or the Commander. */
public final class GenerateActions implements ActionProvider {
    @Override
    public void declare(Actions actions) {
        action(actions, "sao_note_generator_continue", "Continue Notes", selection -> GenerateUi.generate(selection, false));
        action(actions, "sao_note_generator_continue_guided", "Continue Along Last Note",
                selection -> GenerateUi.generate(selection, true));
        action(actions, "sao_note_generator_last_takes", "Show Last Takes", GenerateUi::showLastTakes);
    }

    private static void action(Actions actions, String id, String name, Consumer<Object> run) {
        actions.action(id, name)
               .in(Menu.selection("arranger_clip_instrument_note"), Menu.selection("launcher_clip_instrument_note"),
                   Menu.selection("arranger_instrument_note"), Menu.selection("launcher_instrument_note"))
               .onRun(context -> GenerateUi.guarded(name, () -> run.accept(context.selection())));
    }
}
