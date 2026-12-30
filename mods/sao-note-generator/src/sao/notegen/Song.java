// Owner: GHOST-NOTE (created 2026-12-29)
package sao.notegen;

import bitwig.obf.Eza; // a note
import bitwig.obf.aEj; // the Note Inspector panel
import bitwig.obf.fXv; // the model of a Note Inspector panel
import bitwig.obf.fb2; // a loop region
import bitwig.obf.huh; // a clip
import bitwig.obf.sjS; // a project's transport
import bitwig.obf.zRF; // a selected note in the note editor
import bml.pianoroll.Clip;
import bml.pianoroll.KeySignature;
import bml.pianoroll.Note;
import com.bitwig.flt.app.rTO; // the application
import java.util.stream.IntStream;

/**
 * Tempo, key, clip end and whether a panel shows notes: read through Bitwig's internal names (6.0.11 for Linux;
 * BitwigDrags has the others). The first three are read as the note probe reads them. Not confirmed in Bitwig yet. Everything only
 * reads, and may throw anything: the caller goes on without.
 */
final class Song {
    private Song() {}

    /** Beats per minute at the play position, in the active window's project. */
    static double tempo() {
        sjS transport = rTO.pHh().ACL().Kv1().yos().gws(); // the active window, its project panel, document, transport
        double playhead = transport.Ain().getDoubleValue(); // the play position, in beats
        double step = 1.0 / 64;
        double tempo = 60 * step / (transport.cpf(playhead + step) - transport.cpf(playhead)); // cpf: beats to seconds
        if (!(tempo >= 1 && tempo <= 2000)) {
            throw new IllegalStateException("not a tempo: " + tempo);
        }
        return tempo;
    }

    /** The key at the note. Bitwig keeps one key for the whole project along the arranger's time, so a note in an
     *  arranger clip is asked for with its beat there. */
    static Wire.Key key(Note note) {
        huh clip = (huh) note.clip().bitwigClip();
        double beat = inArranger(clip)
                ? clip.l1J() + note.start() - clip.dw_() // the clip's start, less where its content starts
                : note.start();
        KeySignature key = note.clip().keySignatureAt(beat);
        return new Wire.Key(key.root(), IntStream.range(0, 12).filter(key::inScale).toArray());
    }

    /** Whether the clip is one of its track's arranger clips; a launcher clip isn't. */
    private static boolean inArranger(huh clip) {
        for (Object other : clip.cNe().bZV().OaI().FhI()) { // its track's timelines, the arranger lane of them, its clips
            if (other == clip) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the Inspector panel itself shows notes. PianoRoll.selection(panel) looks for any note editor when it
     * doesn't (audio events have the same panel), and that editor can be another project's. As the framework tells it.
     */
    static boolean showsNotes(Object panel) {
        return panel instanceof aEj notePanel && notePanel.UDI() instanceof fXv model // its model
                && model.eA_().stream().anyMatch(Song::isNote); // its selected items
    }

    /** By exact class, as the framework: a looser answer here would let its search for another editor through. */
    private static boolean isNote(Object item) {
        return item != null && item.getClass() == zRF.class && ((zRF) item).FhI() != null
                && ((zRF) item).FhI().getClass() == Eza.class;
    }

    /** Where the clip stops playing, in the beats its notes use: its length from its offset, or its loop's end if sooner. */
    static double end(Clip clip) {
        huh own = (huh) clip.bitwigClip();
        double offset = own.dw_(); // where its content starts
        double end = offset + own.hzP(); // its length
        if (own.yXe()) { // the loop is on
            fb2 loop = own.DzM(); // the loop region, in the clip's own beats
            if (loop.oNy() > offset) { // its end
                end = Math.min(end, loop.oNy());
            }
        }
        return end;
    }
}
