// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — Guide and Follow
package sao.notegen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import sao.notegen.Wire.NoteData;

/** The block's values, as places in the lists below, and the request made from them. */
public final class Values {
    public static final int TAKES = 4;
    public static final String[] LENGTHS = {"1 bar", "2 bars", "4 bars", "8 bars"};
    public static final String[] JUMPS = {"Off", "1 st", "2 st", "3 st", "4 st", "5 st", "6 st", "7 st", "8 st", "9 st",
            "10 st", "11 st", "12 st"};
    public static final String[] OFF_ON = {"Off", "On"};
    public static final String[] SHAPES = {"Free", "Rise", "Fall", "Arch"};
    public static final String[] GUIDES = {"Off", "Last Note"};
    static final int LENGTH = 2, VARIETY = 50, MAX_JUMP = 0, FOLLOW = 50;    // the defaults a double-click brings back
    private static final int[] BARS = {1, 2, 4, 8};
    private static final int BEATS_PER_BAR = 4;
    private static final String[] SHAPE_WORDS = {"free", "rise", "fall", "arch"};
    private static final double SAME_TIME = 1e-4;               // beats

    public int length = LENGTH;
    public int variety = VARIETY;                               // percent
    public int maxJump = MAX_JUMP;                              // semitones; 0 is Off
    public int inKey = 1;
    public int shape = 0;
    public int guide = 0;
    public int follow = FOLLOW;                                 // percent

    public boolean guided() {
        return guide == 1;
    }

    /** Whether there is anything to follow. */
    public boolean leads() {
        return guided() || shape != 0;
    }

    /** key null: not known, so any pitch may come. */
    public Wire.Request request(int id, List<NoteData> notes, double tempo, Wire.Key key, int seed) {
        return request(id, notes, tempo, key, seed, null);
    }

    /** guide: Guide.points, or null. notes: the line to continue, without the guide note. */
    public Wire.Request request(int id, List<NoteData> notes, double tempo, Wire.Key key, int seed, List<double[]> guide) {
        var line = notes.stream().sorted(Comparator.comparingDouble(NoteData::start)).toList();
        return new Wire.Request(id, tempo, line, key, BARS[length] * BEATS_PER_BAR, TAKES, variety,
                maxJump == 0 ? null : maxJump, null, inKey == 1, SHAPE_WORDS[shape], seed, guide, follow);
    }

    /** What to tell about a request that goes out anyway. clipEnd NaN: not known, so not told. */
    public static List<String> notices(Wire.Request r, boolean tempoRead, double clipEnd) {
        var notices = new ArrayList<String>();
        if (!tempoRead) notices.add("the tempo can't be read, using 120");
        if (r.inKey() && r.key() == null) notices.add("the key can't be read, so any note may come");
        if (r.inKey() && r.key() != null && r.notes().stream().anyMatch(n -> isOutside(r.key(), n.key()))) {
            notices.add("some selected notes are outside the project's key; turn In Key off or set the key");
        }
        if (passesEnd(r, clipEnd)) notices.add("the notes run past the clip's end; to hear them all, make the clip longer and press Generate again");
        return notices;
    }

    private static boolean isOutside(Wire.Key key, int pitch) {
        return IntStream.of(key.scale()).noneMatch(step -> (key.root() + step) % 12 == pitch % 12);
    }

    /** Whether the asked length passes clipEnd. False when that is NaN. As in the engine, the length counts from the bar
     *  line nearest to the end of the last sounding note, or from that end when no bar line is within a beat. */
    public static boolean passesEnd(Wire.Request r, double clipEnd) {
        if (r.guide() != null) return r.guide().getLast()[0] > clipEnd + SAME_TIME;
        double from = r.notes().stream().mapToDouble(n -> n.start() + n.length()).max().orElseThrow();
        double bar = BEATS_PER_BAR * Math.floor(from / BEATS_PER_BAR + 0.5);
        if (Math.abs(bar - from) <= 1) from = bar;
        return from + r.lengthBeats() > clipEnd + SAME_TIME;
    }
}
