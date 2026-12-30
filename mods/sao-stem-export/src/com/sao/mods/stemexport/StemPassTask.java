package com.sao.mods.stemexport;

import bitwig.obf.kd; // the Export Audio task

/**
 * One pass of the queue: Bitwig's own Export Audio task with this pass's render targets and files.
 * Everything else (formats, dither, the progress window, cancelling, error messages) is Bitwig's.
 */
final class StemPassTask extends kd {
    private final StemQueue queue;
    private final int pass;
    private boolean completed;

    StemPassTask(StemQueue queue, int pass) {
        super(queue.document, queue.pass(pass).targets(), queue.pass(pass).paths(), queue.wave, queue.from, queue.to);
        this.queue = queue;
        this.pass = pass;
        if (!queue.isLast(pass)) {
            ((kd) this).cfM = null; // the folder Bitwig's task opens when it's done: only after the last pass
        }
    }

    /** The progress window's text. */
    @Override
    public String cfM() {
        return "Exporting pass " + (pass + 1) + " of " + queue.count();
    }

    /** Bitwig's warning about missing or deactivated plug-ins: before the first pass only. */
    @Override
    public boolean eLY() {
        return pass == 0 && super.eLY();
    }

    /** The user cancelled: no further passes. */
    @Override
    public void fJR() {
        queue.cancel();
        super.fJR();
    }

    /** The pass ended (success or not): Bitwig's completion, then the next pass or the restore. */
    @Override
    public void cfM(boolean success, String message) {
        if (completed) {
            return;
        }
        completed = true;
        boolean next = false;
        try {
            super.cfM(success, message);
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
