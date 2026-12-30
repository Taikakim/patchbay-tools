// Owner: CONTINUITY (created 2026-12-22). Last edited: CONTINUITY 2026-12-22.
package com.sao.mods.stemexport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A tiny OSC client for the SAO Stems controller script (eval/stem_separator/sao_stems/SAOStems.control.js):
 * it listens on 127.0.0.1:8101 and answers on 8102 as /sao/reply rid chunk n json. Used for what only the
 * controller API reaches, such as soloing one Drum Machine pad. Never call it on the document thread: the
 * controller answers later, and the wait would stall Bitwig.
 */
final class Osc {
    private static final int LISTEN = 8101;
    private static final int REPLY = 8102;

    private Osc() {
    }

    /** Sends addr(rid, a, b) and returns the reply's text, or null on timeout or error. */
    static synchronized String call(String addr, int a, int b, int timeoutMs) {
        String rid = "mod" + System.nanoTime();
        try (DatagramSocket socket = new DatagramSocket(null)) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), REPLY));
            byte[] msg = message(addr, rid, a, b);
            socket.send(new DatagramPacket(msg, msg.length, InetAddress.getLoopbackAddress(), LISTEN));
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[65536];
            while (System.currentTimeMillis() < end) {
                socket.setSoTimeout((int) Math.max(1, end - System.currentTimeMillis()));
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    break;
                }
                String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.ISO_8859_1);
                if (text.contains(rid)) {
                    return text;
                }
            }
            Files2.log("no answer from the SAO Stems controller to " + addr + " (is it enabled in Bitwig?)");
            return null;
        } catch (IOException e) {
            Files2.log("OSC " + addr + " failed: " + e);
            return null;
        }
    }

    /** Sends addr(rid, a, b) and returns the reply's text argument joined over its chunks
     *  (/sao/reply rid chunk n text), or null on timeout or error. */
    static synchronized String callText(String addr, int a, int b, int timeoutMs) {
        String rid = "mod" + System.nanoTime();
        try (DatagramSocket socket = new DatagramSocket(null)) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), REPLY));
            byte[] msg = message(addr, rid, a, b);
            socket.send(new DatagramPacket(msg, msg.length, InetAddress.getLoopbackAddress(), LISTEN));
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[65536];
            String[] chunks = null;
            int got = 0;
            while (System.currentTimeMillis() < end) {
                socket.setSoTimeout((int) Math.max(1, end - System.currentTimeMillis()));
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    break;
                }
                List<Object> args = parse(ByteBuffer.wrap(p.getData(), 0, p.getLength()));
                if (args.size() < 4 || !rid.equals(args.get(0))) {
                    continue;
                }
                int ci = ((Number) args.get(1)).intValue();
                int n = ((Number) args.get(2)).intValue();
                if (chunks == null) {
                    chunks = new String[n];
                }
                if (ci >= 0 && ci < chunks.length && chunks[ci] == null) {
                    chunks[ci] = String.valueOf(args.get(3));
                    if (++got == chunks.length) {
                        return String.join("", chunks);
                    }
                }
            }
            Files2.log("no (complete) answer from the SAO Stems controller to " + addr);
            return null;
        } catch (IOException | RuntimeException e) {
            Files2.log("OSC " + addr + " failed: " + e);
            return null;
        }
    }

    /** An OSC message's arguments (s, i, f, d, h; T/F/N as values). */
    private static List<Object> parse(ByteBuffer bb) {
        List<Object> out = new ArrayList<>();
        readStr(bb); // address
        String tags = readStr(bb);
        for (int k = 1; k < tags.length(); k++) {
            switch (tags.charAt(k)) {
                case 's' -> out.add(readStr(bb));
                case 'i' -> out.add(bb.getInt());
                case 'f' -> out.add(bb.getFloat());
                case 'd' -> out.add(bb.getDouble());
                case 'h' -> out.add(bb.getLong());
                case 'T' -> out.add(Boolean.TRUE);
                case 'F' -> out.add(Boolean.FALSE);
                case 'N' -> out.add(null);
                default -> throw new IllegalArgumentException("OSC type " + tags.charAt(k));
            }
        }
        return out;
    }

    private static String readStr(ByteBuffer bb) {
        int start = bb.position();
        int end = start;
        while (bb.get(end) != 0) {
            end++;
        }
        String s = new String(bb.array(), bb.arrayOffset() + start, end - start, StandardCharsets.UTF_8);
        int len = end - start + 1;
        bb.position(start + ((len + 3) / 4) * 4);
        return s;
    }

    /** True when the reply says ok. */
    static boolean ok(String reply) {
        return reply != null && reply.contains("\"ok\":true");
    }

    private static byte[] message(String addr, String rid, int a, int b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        str(out, addr);
        str(out, ",sii");
        str(out, rid);
        out.writeBytes(ByteBuffer.allocate(8).putInt(a).putInt(b).array());
        return out.toByteArray();
    }

    private static void str(ByteArrayOutputStream out, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeBytes(b);
        int pad = 4 - (b.length % 4); // at least one NUL, up to a multiple of 4
        out.writeBytes(new byte[pad]);
    }
}
