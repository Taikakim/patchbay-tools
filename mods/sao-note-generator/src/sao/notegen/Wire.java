// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — guide, follow and progress
package sao.notegen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The lines exchanged with note_engine.py: one JSON object each. Doubles are written by Double.toString,
 *  which keeps the decimal point in every locale. */
public final class Wire {

    public record NoteData(double start, double length, int key, double velocity) {}

    /** scale holds semitones above root. */
    public record Key(int root, int[] scale) {}

    /** key, maxJump, range ({low, high}) and guide ({beat, pitch} each) may be null. With a guide, lengthBeats and shape
     *  don't count. follow: 0 to 100. */
    public record Request(int id, double tempo, List<NoteData> notes, Key key, double lengthBeats, int takes,
            double variety, Integer maxJump, int[] range, boolean inKey, String shape, int seed,
            List<double[]> guide, int follow) {}

    /** The line that stops the running request. */
    static final String CANCEL = "{\"cancel\":true}";

    /** id is -1 when the engine could not read the request; error is null unless this is an error. An error with takes
     *  above 0 is about that take alone, one without ends the request. progress: how much of the take is made, 0 to 1,
     *  in a reply that says only that; -1 in all others. */
    public record Reply(boolean ready, int id, int take, int takes, List<NoteData> notes, String error, double progress) {
        public Reply(boolean ready, int id, int take, int takes, List<NoteData> notes, String error) {
            this(ready, id, take, takes, notes, error, -1);
        }

        public boolean isProgress() {
            return progress >= 0;
        }
    }

    private Wire() {}

    public static String write(Request r) {
        var out = new StringBuilder();
        out.append("{\"id\":").append(r.id()).append(",\"task\":\"continue\",\"tempo\":").append(r.tempo())
                .append(",\"notes\":[");
        var comma = "";
        for (var n : r.notes()) {
            out.append(comma).append("{\"start\":").append(n.start()).append(",\"length\":").append(n.length())
                    .append(",\"key\":").append(n.key()).append(",\"velocity\":").append(n.velocity()).append('}');
            comma = ",";
        }
        out.append("],\"context\":[],\"key\":");
        if (r.key() == null) out.append("null");
        else out.append("{\"root\":").append(r.key().root()).append(",\"scale\":").append(list(r.key().scale()))
                .append('}');
        out.append(",\"length_beats\":").append(r.lengthBeats()).append(",\"takes\":").append(r.takes())
                .append(",\"variety\":").append(r.variety()).append(",\"max_jump\":").append(r.maxJump())
                .append(",\"range\":").append(r.range() == null ? "null" : list(r.range()))
                .append(",\"in_key\":").append(r.inKey()).append(",\"shape\":").append(quote(r.shape()))
                .append(",\"instrument\":null,\"seed\":").append(r.seed()).append(",\"guide\":");
        if (r.guide() == null) out.append("null");
        else {
            comma = "[";
            for (var p : r.guide()) {
                out.append(comma).append('[').append(p[0]).append(',').append(p[1]).append(']');
                comma = ",";
            }
            out.append(']');
        }
        out.append(",\"follow\":").append(r.follow()).append(",\"progress\":true}");
        return out.toString();
    }

    private static String list(int[] values) {
        var out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) out.append(i == 0 ? "" : ",").append(values[i]);
        return out.append(']').toString();
    }

    private static String quote(String text) {
        var out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    /** One line from the engine. Throws IllegalArgumentException for anything else. */
    public static Reply read(String line) {
        try {
            var reader = new Reader(line);
            var map = (Map<?, ?>) reader.value(0);
            reader.end();
            boolean ready = Boolean.TRUE.equals(map.get("ready"));
            var error = (String) map.get("error");
            var list = (List<?>) map.get("notes");
            var progress = (Double) map.get("progress");
            if (!ready && error == null && list == null && progress == null) throw new IllegalArgumentException("not a reply: " + line);
            var notes = new ArrayList<NoteData>();
            if (list != null) {
                for (var item : list) {
                    var n = (Map<?, ?>) item;
                    notes.add(new NoteData(number(n, "start"), number(n, "length"), whole(n, "key", null),
                            number(n, "velocity")));
                }
            }
            return new Reply(ready, whole(map, "id", -1), whole(map, "take", 0), whole(map, "takes", 0),
                    List.copyOf(notes), error,
                    progress == null ? -1 : progress);
        } catch (ClassCastException | NullPointerException | IndexOutOfBoundsException | StackOverflowError e) {
            throw new IllegalArgumentException("unreadable line: " + e, e);
        }
    }

    private static double number(Map<?, ?> map, String name) {
        return (Double) map.get(name);
    }

    /** missing null: the field must be there. */
    private static int whole(Map<?, ?> map, String name, Integer missing) {
        var value = (Double) map.get(name);
        if (value == null) return Objects.requireNonNull(missing, name);
        if (value != value.intValue()) throw new IllegalArgumentException(name + " is not a whole number: " + value);
        return value.intValue();
    }

    /** Just enough JSON: objects, arrays, strings, numbers (as Double), true, false, null. */
    private static final class Reader {
        private static final int MAX_DEPTH = 8;
        private final String text;
        private int at;

        Reader(String text) {
            this.text = text;
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) throw new IllegalArgumentException("nested too deeply");
            if (take('{')) {
                var map = new HashMap<String, Object>();
                if (take('}')) return map;
                do {
                    expect('"');
                    var name = string();
                    expect(':');
                    map.put(name, value(depth + 1));
                } while (take(','));
                expect('}');
                return map;
            }
            if (take('[')) {
                var list = new ArrayList<>();
                if (take(']')) return list;
                do list.add(value(depth + 1));
                while (take(','));
                expect(']');
                return list;
            }
            if (take('"')) return string();
            if (word("true")) return Boolean.TRUE;
            if (word("false")) return Boolean.FALSE;
            if (word("null")) return null;
            int from = at;
            while (at < text.length() && "+-.eE0123456789".indexOf(text.charAt(at)) >= 0) at++;
            var number = Double.parseDouble(text.substring(from, at)); // NumberFormatException is an IllegalArgument
            if (!Double.isFinite(number)) throw new IllegalArgumentException("number too large at " + from);
            return number;
        }

        /** The rest of a string whose opening quote has been read. */
        private String string() {
            var out = new StringBuilder();
            for (char c = text.charAt(at++); c != '"'; c = text.charAt(at++)) {
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char e = text.charAt(at++);
                if (e == 'u') {
                    out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                    at += 4;
                } else {
                    int i = "\"\\/bfnrt".indexOf(e);
                    if (i < 0) throw new IllegalArgumentException("bad escape");
                    out.append("\"\\/\b\f\n\r\t".charAt(i));
                }
            }
            return out.toString();
        }

        private boolean take(char c) {
            skipSpace();
            if (at >= text.length() || text.charAt(at) != c) return false;
            at++;
            return true;
        }

        private void expect(char c) {
            if (!take(c)) throw new IllegalArgumentException("expected " + c + " at " + at);
        }

        private boolean word(String word) {
            skipSpace();
            if (!text.startsWith(word, at)) return false;
            at += word.length();
            return true;
        }

        private void skipSpace() {
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        }

        void end() {
            skipSpace();
            if (at < text.length()) throw new IllegalArgumentException("text after the object");
        }
    }
}
