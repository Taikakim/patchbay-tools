// Owner: CONTINUITY (created 2026-11-18)
// Last edited: CONTINUITY 2026-12-22 — drum pads and sends for the stem export mod
// Last edited: GHOST-NOTE 2026-12-30 — comments shortened for patchbay-tools
//
// SAO Stems: a small Bitwig controller script driven over OSC. It listens on 127.0.0.1:8101 and replies to 127.0.0.1:8102 as
// /sao/reply <reqid> <chunk_i> <n_chunks> <json chunk>. The stem export mod uses /sao/sendmap (every live send),
// /sao/drumkits (every Drum Machine) and /sao/padsolo (solo one pad). Install: see the README one folder up.

loadAPI(19);   // 19: Parameter.hasAutomation()
host.defineController("SAO", "SAO Stems", "0.1", "be327df6-e547-4f9b-8644-e449982c5d9f", "CONTINUITY");
host.defineMidiPorts(0, 0);

var LISTEN_PORT = 8101, REPLY_PORT = 8102;
var NT = 256, ND = 16, NS = 256, NMD = 16, NBS = 64;
var bank, cursor, master, masterDevs, app, reply;
var devBanks = [], parents = [];
var NOTE_TRANSPOSE = java.util.UUID.fromString("0815cd9e-3a31-4429-a268-dabd952a3b68"), NTS = 4, ntParams = [];
var NP = 128, drumCursor, drumDev, drumPads, drumPadDevs = [], padOrig = {};

function mi(v) { v.markInterested(); return v; }

function init() {
   app = host.createApplication();
   mi(app.projectName());
   bank = host.createTrackBank(NT, NBS, 0, true);   // NBS sends per track: write path (cursor sends did not take writes)
   for (var i = 0; i < NT; i++) {
      var t = bank.getItemAt(i);
      mi(t.exists()); mi(t.name()); mi(t.trackType()); mi(t.isGroup()); mi(t.mute()); mi(t.position());
      mi(t.volume().value()); mi(t.volume().displayedValue());
      var par = t.createParentTrack(0, 0); mi(par.exists()); mi(par.name()); mi(par.trackType());
      parents.push(par);
      var db = t.createDeviceBank(ND);
      devBanks.push(db);
      for (var k = 0; k < ND; k++) {
         var d = db.getItemAt(k);
         mi(d.exists()); mi(d.name()); mi(d.isPlugin()); mi(d.isEnabled()); mi(d.presetName());
      }
      var np = [];
      for (var q = 0; q < NTS; q++) {   // live only while that slot holds a Note Transpose
         var c = db.getItemAt(q).createSpecificBitwigDevice(NOTE_TRANSPOSE).createParameter("COARSE");
         mi(c.value()); mi(c.displayedValue()); np.push(c);
      }
      ntParams.push(np);
   }
   cursor = host.createCursorTrack("sao-cursor", "SAO cursor", NS, 0, false);
   mi(cursor.exists()); mi(cursor.name()); mi(cursor.trackType()); mi(cursor.position());
   var sb = cursor.sendBank();
   for (var j = 0; j < NS; j++) {
      var s = sb.getItemAt(j);
      mi(s.exists()); mi(s.name()); mi(s.value()); mi(s.displayedValue()); mi(s.isEnabled()); mi(s.sendMode());
      mi(s.isPreFader()); mi(s.hasAutomation());
   }
   master = host.createMasterTrack(0);
   mi(master.name()); mi(master.volume().value()); mi(master.volume().displayedValue()); mi(master.volume().hasAutomation());
   masterDevs = master.createDeviceBank(NMD);
   for (var m = 0; m < NMD; m++) {
      var md = masterDevs.getItemAt(m);
      mi(md.exists()); mi(md.name()); mi(md.isPlugin()); mi(md.isEnabled()); mi(md.presetName());
   }

   // Drum pads: a cursor of our own that does not follow the user's selection and sits on the track's first instrument
   drumCursor = host.createCursorTrack("sao-drum", "SAO drum", 0, 0, false);
   mi(drumCursor.exists()); mi(drumCursor.name()); mi(drumCursor.position());
   drumDev = drumCursor.createCursorDevice("sao-drumdev", "SAO drum device", 0,
      com.bitwig.extension.controller.api.CursorDeviceFollowMode.FIRST_INSTRUMENT);
   mi(drumDev.exists()); mi(drumDev.name()); mi(drumDev.hasDrumPads());
   drumPads = drumDev.createDrumPadBank(NP);
   mi(drumPads.scrollPosition()); drumPads.scrollPosition().set(0);
   for (var p = 0; p < NP; p++) {
      var pd = drumPads.getItemAt(p); mi(pd.exists()); mi(pd.name()); mi(pd.solo()); mi(pd.mute());
      var pdb = pd.createDeviceBank(1); mi(pdb.getItemAt(0).exists()); mi(pdb.getItemAt(0).name());
      drumPadDevs.push(pdb);
   }

   var osc = host.getOscModule();
   var space = osc.createAddressSpace();
   reply = osc.connectToUdpServer("127.0.0.1", REPLY_PORT, null);
   function reg(addr, fn) {
      space.registerMethod(addr, "*", addr, function (src, msg) {
         var rid = String(msg.getString(0));
         try { var res = fn(msg); host.requestFlush(); send(rid, res); }
         catch (e) { send(rid, { ok: false, error: String(e) }); }
      });
   }
   reg("/sao/ping", function (m) { return { ok: true, api: host.getHostApiVersion(), nt: NT, ns: NS }; });
   reg("/sao/scan", function (m) { return { ok: true, tracks: scanTracks(), master: scanMaster() }; });
   reg("/sao/select", function (m) { cursor.selectChannel(bank.getItemAt(m.getInt(1))); return { ok: true }; });
   reg("/sao/sends", function (m) { return { ok: true, cursor: cursorInfo(), sends: scanSends() }; });
   reg("/sao/copy_track", function (m) {
      var t = bank.getItemAt(m.getInt(1));
      if (!t.exists().get()) return { ok: false, error: "no track at index" };
      // Bitwig 6.0.11 (2026-11-19): afterTrackInsertionPoint().copyTracks(t) and a bare duplicate() both silently did
      // nothing; duplicate() works once the track is selected in the mixer. The copy lands right after the original,
      // same name, devices and fader; every track's send to it starts at -inf.
      t.selectInMixer();
      t.duplicate();
      return { ok: true, copied: String(t.name().get()) };
   });
   reg("/sao/select_mixer", function (m) { bank.getItemAt(m.getInt(1)).selectInMixer(); return { ok: true }; });
   reg("/sao/duplicate_selected", function (m) { app.getAction("Duplicate").invoke(); return { ok: true }; });
   reg("/sao/delete_track", function (m) {
      var t = bank.getItemAt(m.getInt(1));
      if (String(t.name().get()) != String(m.getString(2))) return { ok: false, error: "name mismatch, not deleting" };
      t.deleteObject(); return { ok: true };
   });
   reg("/sao/rename", function (m) {
      var t = bank.getItemAt(m.getInt(1)); t.name().set(String(m.getString(2))); return { ok: true };
   });
   reg("/sao/send_set", function (m) {   // debug/primitive: value only, double from a string arg (no float32 loss)
      cursor.sendBank().getItemAt(m.getInt(1)).value().setImmediately(parseFloat(String(m.getString(2)))); return { ok: true };
   });
   reg("/sao/send_mode", function (m) {
      cursor.sendBank().getItemAt(m.getInt(1)).sendMode().set(String(m.getString(2))); return { ok: true };
   });
   reg("/sao/tsend_set", function (m) {   // track i, send j, value as string (double precision)
      var s2 = bank.getItemAt(m.getInt(1)).sendBank().getItemAt(m.getInt(2));
      s2.value().setImmediately(parseFloat(String(m.getString(3)))); return { ok: true };
   });
   reg("/sao/send_try", function (m) {   // debug: write variants. how: imm | param | raw
      var s3 = cursor.sendBank().getItemAt(m.getInt(1)), v = parseFloat(String(m.getString(2))), how = String(m.getString(3));
      if (how == "imm") s3.value().setImmediately(v);
      else if (how == "param") s3.set(v);
      else if (how == "raw") s3.setRaw(v);
      else if (how == "touch") { s3.touch(true); s3.value().set(v); s3.touch(false); }
      return { ok: true, how: how };
   });
   reg("/sao/send_zero", function (m) {
      var s = cursor.sendBank().getItemAt(m.getInt(1)); s.value().setImmediately(0.0); return { ok: true };
   });
   reg("/sao/send_move", function (m) {   // cursor track: dst := src (exact value + mode), src := 0
      var sb2 = cursor.sendBank(), a = sb2.getItemAt(m.getInt(1)), b = sb2.getItemAt(m.getInt(2));
      var v = a.value().get(), mode = String(a.sendMode().get());
      // setImmediately: plain value().set() from an OSC callback was ignored repeatedly on 6.0.11 (2026-11-19);
      // the client reads every write back.
      b.isEnabled().set(true); b.sendMode().set(mode); b.value().setImmediately(v); a.value().setImmediately(0.0);
      return { ok: true, value: v, mode: mode };
   });
   reg("/sao/master_volume", function (m) { master.volume().value().setImmediately(m.getFloat(1)); return { ok: true }; });
   reg("/sao/master_device_enable", function (m) {
      masterDevs.getItemAt(m.getInt(1)).isEnabled().set(m.getInt(2) != 0); return { ok: true };
   });
   reg("/sao/actions", function (m) {
      var out = [], acts = app.getActions(), q = String(m.getString(1)).toLowerCase();
      for (var i = 0; i < acts.length; i++) {
         var id = String(acts[i].getId()), nm = String(acts[i].getName());
         if (!q || id.toLowerCase().indexOf(q) >= 0 || nm.toLowerCase().indexOf(q) >= 0) out.push([id, nm]);
      }
      return { ok: true, actions: out };
   });
   // Deferred replies: moving a cursor takes effect asynchronously, so these answer after a short wait.
   function regLater(addr, ms, before, after) {
      space.registerMethod(addr, "*", addr, function (src, msg) {
         var rid = String(msg.getString(0));
         try {
            var ctx = before(msg); host.requestFlush();
            host.scheduleTask(function () {
               try { var res = after(msg, ctx); host.requestFlush(); send(rid, res); }
               catch (e) { send(rid, { ok: false, error: String(e) }); }
            }, ms);
         } catch (e) { send(rid, { ok: false, error: String(e) }); }
      });
   }
   function pointAt(m) {   // track i (flat bank index); returns i
      var i = m.getInt(1), t = bank.getItemAt(i);
      if (!t.exists().get()) throw "no track " + i;
      drumCursor.selectChannel(t); drumPads.scrollPosition().set(0);
      return i;
   }
   regLater("/sao/drumpads", 400, pointAt, function (m, i) {   // track i -> its first instrument's pads
      return { ok: true, i: i, track: String(drumCursor.name().get()), device: drumDev.exists().get() ? String(drumDev.name().get()) : null,
               drum_pads: drumDev.hasDrumPads().get(), pad_scroll: drumPads.scrollPosition().get(), pads: padList() };
   });
   regLater("/sao/padsolo", 300, pointAt, function (m, i) {   // track i, MIDI note k: solo only pad k; k < 0: put the solos back
      var k = m.getInt(2);
      if (String(drumCursor.name().get()) !== String(bank.getItemAt(i).name().get())) return { ok: false, error: "cursor did not move to track " + i };
      if (!drumDev.hasDrumPads().get()) return { ok: false, error: "track " + i + " has no drum pads on its first instrument" };
      var sc = drumPads.scrollPosition().get();
      if (padOrig[i] === undefined) {   // the user's own pad solos, kept until restored
         padOrig[i] = {};
         for (var p = 0; p < NP; p++) if (drumPads.getItemAt(p).exists().get()) padOrig[i][p + sc] = drumPads.getItemAt(p).solo().get();
      }
      var found = k < 0;
      for (var q = 0; q < NP; q++) {
         var pd = drumPads.getItemAt(q), note = q + sc;
         if (!pd.exists().get()) continue;
         if (k < 0) { if (padOrig[i][note] !== undefined) pd.solo().set(padOrig[i][note]); }
         else { pd.solo().set(note === k); if (note === k) found = true; }
      }
      if (k < 0) delete padOrig[i];
      return found ? { ok: true, i: i, note: k, scroll: sc } : { ok: false, error: "no pad at note " + k };
   });
   // All drum kits at once, for the stem-export mod: tracks whose first instrument is a Drum Machine with 2+ used,
   // unmuted pads. Plain-text reply (rows "trackIndex<TAB>trackName<TAB>note<TAB>padName"), one track per 400 ms.
   space.registerMethod("/sao/drumkits", "*", "/sao/drumkits", function (src, msg) {
      var rid = String(msg.getString(0)), cand = [], rows = [], k = 0;
      for (var i = 0; i < NT; i++) {
         var t = bank.getItemAt(i);
         if (!t.exists().get()) continue;
         var dl = devList(devBanks[i], ND);
         for (var d = 0; d < dl.length; d++) if (dl[d].name === "Drum Machine") { cand.push(i); break; }
      }
      function clean(x) { return String(x).replace(/[\t\n\r]+/g, " "); }
      function step() {
         if (k >= cand.length) { sendText(rid, rows.join("\n")); return; }
         var ti = cand[k++];
         drumCursor.selectChannel(bank.getItemAt(ti)); drumPads.scrollPosition().set(0); host.requestFlush();
         host.scheduleTask(function () {
            try {
               var tname = String(bank.getItemAt(ti).name().get());
               if (String(drumCursor.name().get()) === tname && drumDev.hasDrumPads().get()
                   && String(drumDev.name().get()) === "Drum Machine") {
                  var ps = padList(), use = [];
                  for (var q = 0; q < ps.length; q++) if (!ps[q].mute) use.push(ps[q]);
                  if (use.length >= 2)
                     for (var u = 0; u < use.length; u++) rows.push([ti, clean(tname), use[u].note, clean(use[u].name)].join("\t"));
               }
            } catch (e) { host.println("SAO Stems: drumkits: " + e); }
            step();
         }, 400);
      }
      step();
   });
   // Live sends of every track, for the stem-export mod: rows "trackIndex<TAB>trackName<TAB>effectTrackName" where the send
   // is enabled, above 0 and louder than -80 dB, or automated. Walks the SAO cursor, one track per 150 ms.
   space.registerMethod("/sao/sendmap", "*", "/sao/sendmap", function (src, msg) {
      var rid = String(msg.getString(0)), cand = [], rows = [], k = 0;
      for (var i = 0; i < NT; i++) {
         var t = bank.getItemAt(i);
         if (!t.exists().get()) continue;
         var ty = String(t.trackType().get());
         if (ty === "Master" || ty === "Effect") continue;
         cand.push(i);
      }
      function clean(x) { return String(x).replace(/[\t\n\r]+/g, " "); }
      var tries = 0;
      function step() {
         if (k >= cand.length) { sendText(rid, rows.join("\n")); return; }
         var ti = cand[k];
         cursor.selectChannel(bank.getItemAt(ti)); host.requestFlush();
         host.scheduleTask(function () {
            try {
               var tname = String(bank.getItemAt(ti).name().get());
               if (String(cursor.name().get()) !== tname) {
                  if (++tries < 4) { step(); return; }   // the cursor has not arrived yet: wait again
                  rows.push([ti, clean(tname), "?"].join("\t"));
               }
               else {
                  var ss = scanSends();
                  for (var q = 0; q < ss.length; q++) {
                     var x = ss[q], db = parseFloat(String(x.disp));
                     var live = x.enabled && x.value > 0 && (isNaN(db) || db > -80);
                     if (live || x.automated) rows.push([ti, clean(tname), clean(x.name)].join("\t"));
                  }
               }
            } catch (e) { host.println("SAO Stems: sendmap: " + e); }
            k++; tries = 0;
            step();
         }, 150 + 150 * tries);
      }
      step();
   });
   // Pitch augmentation: Note Transpose at slot k of track i. Insertion is asynchronous, so the client polls nt_get.
   function ntCheck(m) {
      var i = m.getInt(1), k = m.getInt(2), pn = String(app.projectName().get());
      if (!/\[p[+-]\d+\]/.test(pn)) throw "open project '" + pn + "' is not a pitched copy (no [p+N] in its name)";
      if (i < 0 || i >= NT || !bank.getItemAt(i).exists().get()) throw "no track " + i;
      if (k < 0 || k >= NTS) throw "slot " + k + " out of range";
      return { i: i, k: k, dev: devBanks[i].getItemAt(k) };
   }
   function ntInfo(c) {
      var here = c.dev.exists().get() && String(c.dev.name().get()) === "Note Transpose";
      return { ok: true, i: c.i, k: c.k, here: here, raw: here ? ntParams[c.i][c.k].value().getRaw() : null,
               disp: here ? String(ntParams[c.i][c.k].displayedValue().get()) : null };
   }
   reg("/sao/project", function (m) { return { ok: true, name: String(app.projectName().get()) }; });
   reg("/sao/nt_get", function (m) { return ntInfo(ntCheck(m)); });
   reg("/sao/nt_insert", function (m) {
      var c = ntCheck(m);
      if (!c.dev.exists().get()) throw "no device at slot " + c.k + " to insert before";
      if (String(c.dev.name().get()) === "Note Transpose") throw "slot " + c.k + " already holds a Note Transpose";
      c.dev.beforeDeviceInsertionPoint().insertBitwigDevice(NOTE_TRANSPOSE);
      return { ok: true };
   });
   reg("/sao/nt_set", function (m) {
      var c = ntCheck(m);
      if (!ntInfo(c).here) throw "no Note Transpose at slot " + c.k;
      ntParams[c.i][c.k].value().setRaw(m.getInt(3));
      return { ok: true };
   });
   reg("/sao/action", function (m) {
      var a = app.getAction(String(m.getString(1)));
      if (a == null) return { ok: false, error: "no such action" };
      a.invoke(); return { ok: true };
   });
   osc.createUdpServer(LISTEN_PORT, space);
   host.println("SAO Stems: OSC on " + LISTEN_PORT + ", replies to " + REPLY_PORT);
}

function devList(db, n) {
   var out = [];
   for (var k = 0; k < n; k++) {
      var d = db.getItemAt(k);
      if (!d.exists().get()) continue;
      out.push({ k: k, name: String(d.name().get()), plugin: d.isPlugin().get(), enabled: d.isEnabled().get(),
                 preset: String(d.presetName().get()) });
   }
   return out;
}

function padList() {
   var out = [], sc = drumPads.scrollPosition().get();
   for (var p = 0; p < NP; p++) {
      var pd = drumPads.getItemAt(p), d = drumPadDevs[p].getItemAt(0);
      if (!d.exists().get()) continue;   // an empty pad
      out.push({ note: p + sc, name: String(pd.name().get()), device: String(d.name().get()), solo: pd.solo().get(), mute: pd.mute().get() });
   }
   return out;
}

function scanTracks() {
   var out = [];
   for (var i = 0; i < NT; i++) {
      var t = bank.getItemAt(i);
      if (!t.exists().get()) continue;
      out.push({ i: i, name: String(t.name().get()), type: String(t.trackType().get()), group: t.isGroup().get(),
                 pos: t.position().get(), mute: t.mute().get(), vol: t.volume().value().get(),
                 vol_disp: String(t.volume().displayedValue().get()), devices: devList(devBanks[i], ND),
                 parent: parents[i].exists().get() ? String(parents[i].name().get()) : null,
                 parent_type: parents[i].exists().get() ? String(parents[i].trackType().get()) : null });
   }
   return out;
}

function scanMaster() {
   return { name: String(master.name().get()), vol: master.volume().value().get(),
            vol_disp: String(master.volume().displayedValue().get()),
            vol_automated: master.volume().hasAutomation().get(), devices: devList(masterDevs, NMD) };
}

function cursorInfo() {
   return { exists: cursor.exists().get(), name: String(cursor.name().get()), type: String(cursor.trackType().get()),
            pos: cursor.position().get() };
}

function scanSends() {
   var out = [], sb = cursor.sendBank();
   for (var j = 0; j < NS; j++) {
      var s = sb.getItemAt(j);
      if (!s.exists().get()) continue;
      out.push({ j: j, name: String(s.name().get()), value: s.value().get(), disp: String(s.displayedValue().get()),
                 enabled: s.isEnabled().get(), mode: String(s.sendMode().get()), pre: s.isPreFader().get(),
                 automated: s.hasAutomation().get() });
   }
   return out;
}

function sendText(rid, txt) {   // like send(), but the text is not JSON
   var CH = 6000, n = Math.max(1, Math.ceil(txt.length / CH));
   for (var c = 0; c < n; c++) reply.sendMessage("/sao/reply", rid, c, n, txt.substring(c * CH, (c + 1) * CH));
}

function send(rid, obj) {
   var txt = JSON.stringify(obj), CH = 6000, n = Math.max(1, Math.ceil(txt.length / CH));
   for (var c = 0; c < n; c++) reply.sendMessage("/sao/reply", rid, c, n, txt.substring(c * CH, (c + 1) * CH));
}

function flush() {}
function exit() { host.println("SAO Stems: exit"); }
