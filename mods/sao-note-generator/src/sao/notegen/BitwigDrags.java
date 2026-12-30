// Owner: GHOST-NOTE (created 2026-12-29)
package sao.notegen;

import bitwig.obf.Rtx;
import bitwig.obf.bBW;
import bitwig.obf.bOO;
import bitwig.obf.huh; // a clip
import bitwig.obf.i2J;
import bitwig.obf.pBL;
import bitwig.obf.tVr;
import bitwig.obf.yDd;
import bitwig.obf.yki; // an edit Bitwig previews while the mouse drags: a clip's end or place, notes, automation
import bml.api.At;
import bml.api.Hook;
import bml.pianoroll.Clip;

/**
 * Keeps our preview and Bitwig's own drags apart. A project has one preview slot, and Bitwig casts what it finds there
 * to its own class without looking: dragging a clip's end while a take showed crashed Bitwig (2026-12-29, 6.0.11,
 * ClassCastException in Jjf.ARH).
 */
public final class BitwigDrags {
    private BitwigDrags() {}

    /** Before each step of such a drag looks at the preview: ours goes, and Bitwig starts one of its own. */
    @Hook(target = yki.class, method = "BSK", at = At.ENTRY, id = "end-preview-before-drag")
    public static void beforeStep() {
        GenerateUi.bitwigDrags();
    }

    /** Whether the clip's project shows the preview of a value being dragged in the Inspector. Each next step of those
     *  casts what is in the slot to one of these classes, so nothing may take its place until the drag is over. */
    static boolean isDraggingValue(Clip clip) {
        Object shown = ((huh) clip.bitwigClip()).tFH().SvH(); // its project's preview
        return shown instanceof yDd || shown instanceof bBW || shown instanceof Rtx || shown instanceof pBL
                || shown instanceof i2J || shown instanceof tVr || shown instanceof bOO;
    }
}
