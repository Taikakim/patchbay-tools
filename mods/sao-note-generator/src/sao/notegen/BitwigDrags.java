// Owner: GHOST-NOTE (created 2026-12-29)
package sao.notegen;

import bitwig.obf.yxQ;
import bitwig.obf.yTL;
import bitwig.obf.RaQ;
import bitwig.obf.pBi; // a clip
import bitwig.obf.bCw;
import bitwig.obf.raA;
import bitwig.obf.RUA;
import bitwig.obf.iGa;
import bitwig.obf.qMX; // an edit Bitwig previews while the mouse drags: a clip's end or place, notes, automation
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
    @Hook(target = qMX.class, method = "hDc", at = At.ENTRY, id = "end-preview-before-drag")
    public static void beforeStep() {
        GenerateUi.bitwigDrags();
    }

    /** Whether the clip's project shows the preview of a value being dragged in the Inspector. Each next step of those
     *  casts what is in the slot to one of these classes, so nothing may take its place until the drag is over. */
    static boolean isDraggingValue(Clip clip) {
        Object shown = ((pBi) clip.bitwigClip()).oQj().Sxo(); // its project's preview
        return shown instanceof iGa || shown instanceof yTL || shown instanceof yxQ || shown instanceof raA
                || shown instanceof bCw || shown instanceof RUA || shown instanceof RaQ;
    }
}
