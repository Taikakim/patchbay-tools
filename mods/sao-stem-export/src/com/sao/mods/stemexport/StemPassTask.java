package com.sao.mods.stemexport;

import bitwig.obf.elU; // the Export Audio task

/**
 * One pass of the queue: Bitwig's own Export Audio task with this pass's render targets and files.
 * Everything else (formats, dither, the progress window, cancelling, error messages) is Bitwig's.
 */
final class StemPassTask extends elU {
    private final StemQueue queue;
    private final int pass;
    private boolean completed;

    StemPassTask(StemQueue queue, int pass) {
        super(queue.document, queue.pass(pass).targets(), queue.pass(pass).paths(), queue.wave, queue.from, queue.to);
        this.queue = queue;
        this.pass = pass;
        if (!queue.isLast(pass)) {
            ((elU) this).FhI = null; // the folder Bitwig's task opens when it's done: only after the last pass
        }
    }

    /** The progress window's text. */
    @Override
    public String FhI() {
        return "Exporting pass " + (pass + 1) + " of " + queue.count();
    }

    /** Bitwig's warning about missing or deactivated plug-ins: before the first pass only. */
    @Override
    public boolean JsS() {
        return pass == 0 && super.JsS();
    }

    /** The user cancelled: no further passes. */
    @Override
    public void guU() {
        queue.cancel();
        super.guU();
    }

    /** The pass ended (success or not): Bitwig's completion, then the next pass or the restore. */
    @Override
    public void FhI(boolean success, String message) {
        if (completed) {
            return;
        }
        completed = true;
        boolean next = false;
        try {
            super.FhI(success, message);
            Files2.log("pass " + (pass + 1) + "/" + queue.count() + (success ? " done" : " FAILED: " + message));
            next = queue.passDone(pass, success);
        } catch (Throwable t) {
            Files2.log("pass " + (pass + 1) + ": completion failed: " + t);
            next = false;
        } finally {
            if (!next) {
                queue.restore();
            }
        }
        if (next) {
            queue.scheduleNext();
        }
    }
}
