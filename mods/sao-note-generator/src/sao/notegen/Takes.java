// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — how far the take being made is; the last takes can come back
package sao.notegen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import sao.notegen.Wire.NoteData;
import sao.notegen.Wire.Reply;

/** The current request: the notes it was asked on, its takes in the order they arrived, which one is shown, and what
 *  the user has been told about it. Places count from 0. */
public final class Takes {
    /** What is told once per request. */
    public enum Notice { ERROR, NOT_DRAWN, CUTS }

    private final Set<Notice> told = EnumSet.noneOf(Notice.class);
    private Set<?> askedOn = Set.of();
    private final List<List<NoteData>> arrived = new ArrayList<>();
    private int lastId;
    private int current;        // 0: no request is waiting, so every reply is late
    private int wanted;
    private int place;
    private int making;         // the take being made, from 1; 0 when none is
    private double part;        // how much of it is made, 0 to 1
    private List<List<NoteData>> last = List.of(); // the takes of the last request that had any, once it is over
    private int lastPlace;
    private boolean stopped;    // what still arrives was on its way and is dropped

    /** Forgets the request before and returns the new one's id. An id is never used twice. */
    public int start(int wanted, Collection<?> notes) {
        clear();
        askedOn = Set.copyOf(notes);
        this.wanted = wanted;
        current = ++lastId;
        making = 1;
        part = 0;
        stopped = false;
        return current;
    }

    /** Whether the reply answers the current request. The engine sends -1 when it could not read an id. */
    public boolean isCurrent(Reply r) {
        return current != 0 && (r.id() == current || r.id() == -1);
    }

    public boolean isCurrent(int id) {
        return current != 0 && id == current;
    }

    /** Whether these are the notes the current request was asked on, in any order. */
    public boolean isAskedOn(Collection<?> notes) {
        return !isIdle() && !askedOn.isEmpty() && askedOn.equals(Set.copyOf(notes));
    }

    /** Whether the user is still to see something: no take has arrived, and no error was told. */
    public boolean isWaiting() {
        return !isIdle() && arrived.isEmpty() && !told.contains(Notice.ERROR);
    }

    /** True the first time in a request: tell it now. */
    public boolean once(Notice notice) {
        return !isIdle() && told.add(notice);
    }

    /** No request is current. */
    public boolean isIdle() {
        return current == 0;
    }

    /** False when nothing was added: an old id, an error, or no notes. The first take is shown at once. */
    public boolean add(Reply r) {
        if (stopped || !isCurrent(r.id()) || r.error() != null || r.notes().isEmpty() || arrived.size() >= wanted) {
            return false;
        }
        arrived.add(r.notes());
        making = after(r);
        part = 0;
        return true;
    }

    /** Notes an error of the current request. True when to tell it: it ended the request, or no take at all has notes. */
    public boolean fail(Reply r) {
        if (stopped || !isCurrent(r)) return false;
        making = after(r);
        part = 0;
        return r.takes() == 0 || making == 0 && arrived.isEmpty();
    }

    /** The take made after this reply; 0 after the last, and after an error that names no take. */
    private static int after(Reply r) {
        return r.take() >= r.takes() - 1 ? 0 : r.take() + 2;
    }

    /** Notes how far the take being made is. False when that is no news. */
    public boolean advance(Reply r) {
        if (!r.isProgress() || !isCurrent(r.id()) || r.take() + 1 != making || r.progress() <= part) return false;
        part = Math.min(1, r.progress());
        return true;
    }

    /** No more takes are coming; those that have arrived stay. */
    public void stop() {
        stopped = true;
        making = 0;
        part = 0;
    }

    public boolean isMaking() {
        return making > 0;
    }

    /** How much of all the takes is made, 0 to 1. */
    public double done() {
        if (isIdle()) return 0;
        return making == 0 ? 1 : (making - 1 + part) / wanted;
    }

    /** For the block: "making 2 of 4, 40 %", "4 ready", or empty. */
    public String progress() {
        if (making > 0) {
            int percent = (int) Math.round(part * 100);
            return "making " + making + " of " + wanted + (percent == 0 ? "" : ", " + percent + " %");
        }
        return arrived.isEmpty() ? "" : arrived.size() + " ready";
    }

    /** The shown take's notes; empty when none has arrived. */
    public List<NoteData> shown() {
        return arrived.isEmpty() ? List.of() : arrived.get(place);
    }

    /** Shows this take; one that isn't there leaves the current one. */
    public void show(int i) {
        if (i >= 0 && i < arrived.size()) place = i;
    }

    public int place() {
        return place;
    }

    public int count() {
        return arrived.size();
    }

    /** Whether there are takes to bring back. */
    public boolean hasLast() {
        return isIdle() && !last.isEmpty();
    }

    /** Brings back the last takes, as if asked for on these notes. False when there are none. */
    public boolean recall(Collection<?> notes) {
        clear();
        if (last.isEmpty()) return false;
        askedOn = Set.copyOf(notes);
        current = ++lastId; // the engine never heard of it, so nothing more arrives
        stopped = true;
        arrived.addAll(last);
        wanted = arrived.size();
        place = lastPlace;
        return true;
    }

    /** No takes and no request: late replies are refused. */
    public void clear() {
        if (!arrived.isEmpty()) {
            last = List.copyOf(arrived);
            lastPlace = place;
        }
        arrived.clear();
        told.clear();
        askedOn = Set.of();
        current = 0;
        place = 0;
        making = 0;
        part = 0;
    }
}
