// Owner: GHOST-NOTE (created 2026-12-30)
package sao.notegen;

import java.util.ArrayList;
import java.util.List;
import sao.notegen.Wire.NoteData;

/** The guide: one long note after the phrase, whose place, length and pitch curve say where the new melody goes. */
public final class Guide {
    /** How far the phrase's last note may reach into the guide, in beats: a legato line drawn by hand often does. */
    private static final double OVERLAP = 0.25;

    /** Shorter leaves no room for a melody. It also catches a note of the phrase taken for a guide by mistake. */
    private static final double SHORTEST = 1;

    private Guide() {}

    /** The guide's place among the selected notes: the last to start. Throws IllegalArgumentException, with what to
     *  tell the user, when it can't be one. */
    public static int of(List<NoteData> notes) {
        int guide = 0;
        for (int i = 1; i < notes.size(); i++) {
            if (notes.get(i).start() > notes.get(guide).start()) guide = i;
        }
        if (notes.size() < 2) {
            throw new IllegalArgumentException("select the notes to continue and, after them, the guide note");
        }
        double start = notes.get(guide).start();
        for (int i = 0; i < notes.size(); i++) {
            var note = notes.get(i);
            if (i != guide && (note.start() >= start || note.start() + note.length() > start + OVERLAP)) {
                throw new IllegalArgumentException("the guide note must start after the other notes end");
            }
        }
        if (notes.get(guide).length() < SHORTEST - 1e-6) {
            throw new IllegalArgumentException("the guide note is too short: make it at least a beat long");
        }
        return guide;
    }

    /** {beat, pitch} from the note's start to its end. curve holds {beat, semitones} in time order; it is level before
     *  its first point and after its last, and may be empty. */
    public static List<double[]> points(NoteData note, List<double[]> curve) {
        double start = note.start(), end = start + note.length();
        var points = new ArrayList<double[]>();
        points.add(new double[] {start, note.key() + height(curve, start, false)});
        for (var p : curve) {
            if (p[0] > start && p[0] < end) points.add(new double[] {p[0], note.key() + p[1]});
        }
        points.add(new double[] {end, note.key() + height(curve, end, true)});
        return points;
    }

    /** The curve at a beat. Where it steps, two points on one beat, `before` takes the first. */
    private static double height(List<double[]> curve, double beat, boolean before) {
        if (curve.isEmpty()) return 0;
        double[] last = curve.get(0);
        for (var p : curve) {
            if (before ? p[0] >= beat : p[0] > beat) {
                return p[0] <= last[0] ? p[1] : last[1] + (p[1] - last[1]) * (beat - last[0]) / (p[0] - last[0]);
            }
            last = p;
        }
        return last[1];
    }
}
