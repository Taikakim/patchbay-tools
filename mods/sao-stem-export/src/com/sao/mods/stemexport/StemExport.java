package com.sao.mods.stemexport;

import bitwig.obf.xJo; // a track in the project (audio, instrument, hybrid, group, effect, master)
import bitwig.obf.Yhp; // the render settings an export task runs with (formats, tap point, real-time)
import bitwig.obf.kd; // the Export Audio task (one render target per exported track)
import bml.api.Arg;
import bml.api.At;
import bml.api.Bml;
import bml.api.Hook;
import bml.api.This;
import com.bitwig.flt.document.core.master.g2L; // the project document

import java.nio.file.Files;
import java.util.List;

/**
 * SAO: Stem Export by Plan. The hooks: note the export request, then start either Bitwig's own
 * export or the queue of passes from the plan file.
 */
public final class StemExport {
    static final Bml.Mod MOD = Bml.mod("sao-stem-export");

    /** The export request seen at the start of the document's export method, for the start hook below. */
    private static final ThreadLocal<Request> REQUEST = new ThreadLocal<>();

    private StemExport() {
    }

    /** Document: note what is being exported (tracks, files, WAV or not, time range) and write the census. */
    @Hook(id = "note-export-request", target = g2L.class,
          method = "MRY(Ljava/util/List;[Ljava/lang/String;ZZLbuR;ZLoXh;ZLpME;ZLoBq;DDLgx3;LRN1;ZZI)V",
          at = At.ENTRY)
    public static void noteRequest(@This g2L document, @Arg(0) List tracks, @Arg(1) String[] paths,
                                   @Arg(2) boolean wave, @Arg(11) double from, @Arg(12) double to) {
        try {
            REQUEST.set(new Request(document, tracks, paths, wave, from, to));
            StemQueue.writeCensus(document);
        } catch (Throwable t) {
            REQUEST.remove();
            Files2.log("could not note the export request: " + t);
        }
    }

    /**
     * Document: the call that starts the Export Audio task. Into a folder whose name ends in "stems" the
     * queue of passes built from the project runs instead; anything else starts as in Bitwig.
     */
    @Hook(id = "start-export", target = g2L.class,
          method = "MRY(Ljava/util/List;[Ljava/lang/String;ZZLbuR;ZLoXh;ZLpME;ZLoBq;DDLgx3;LRN1;ZZI)V",
          at = At.REPLACE_CALL, callOwner = kd.class, call = "MRY(LYhp;)V", occurrence = 1)
    public static void startExport(kd task, Yhp settings) {
        Request request = REQUEST.get();
        REQUEST.remove();
        StemQueue queue = null;
        if (request != null) { // a stem export when the chosen folder ends in "stems"
            try {
                queue = StemQueue.plan(request);
            } catch (Throwable t) {
                Files2.log("could not plan the export; exporting as Bitwig does: " + t);
                queue = null;
            }
        }
        if (queue == null) {
            task.MRY(settings); // Bitwig's own export
            return;
        }
        queue.start(settings);
    }

    /** What the document was asked to export. */
    record Request(g2L document, List tracks, String[] paths, boolean wave, double from, double to) {
    }
}
