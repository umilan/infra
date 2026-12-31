package com.umilan.irremote;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Minimal classic-Bluetooth (RFCOMM / SPP) link for the projection-mapping app.
 *
 * Newline-delimited UTF-8 text protocol. Android &lt;-&gt; Android only — iOS blocks
 * classic SPP for third-party apps, which is why this app is Android-to-Android.
 *
 * One side calls {@link #serve} (the projector), the other {@link #connect} (the
 * phone). Pair the two devices in Android's Bluetooth settings first. We use
 * INSECURE RFCOMM on both ends: it avoids link-key negotiation quirks on cheap
 * projector firmware and is the most compatible choice for app-to-app SPP.
 *
 * All listener callbacks are delivered on the main (UI) thread.
 */
public class BtLink {

    /** App-specific SPP service UUID — identical on both ends. */
    public static final UUID UUID_SPP =
            UUID.fromString("7f3a1c90-5b2e-4d6a-9c11-a1b2c3d4e5f6");

    private static final String SERVICE_NAME = "ProjMap";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String POISON = "\u0000__poison__";

    /** Idle keepalive. When no real data is queued we send PING every
     *  HEARTBEAT_MS; if the peer has silently gone away (half-open RFCOMM link,
     *  common after Wi-Fi interference or the projector blinking out) the write
     *  fails within a couple of seconds, which tears the stale link down and lets
     *  the projector re-listen — otherwise a blocked reader would wait forever
     *  and the two devices would stay "paired" with no live connection. */
    private static final String PING = "PING";
    private static final long HEARTBEAT_MS = 2500;

    public interface Listener {
        /** Socket opened (handshake not yet confirmed). */
        void onConnected(String remoteName);
        /** First line received from the peer — the link is live in BOTH directions
         *  (the peer's app, not just its Bluetooth stack, is answering). Only now is
         *  it safe to leave the pairing/diagnostic screen. */
        void onReady(String remoteName);
        /** A line of application data (keepalive PINGs are filtered out). */
        void onLine(String line);
        /** Human-readable progress/diagnostic line for the pairing screen. */
        void onStatus(String msg);
        void onClosed(String reason);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final BlockingQueue<String> outbox = new LinkedBlockingQueue<>();

    private volatile boolean running = true;
    private volatile boolean closed = false;
    private BluetoothServerSocket server;
    private BluetoothSocket sock;
    private OutputStream out;

    private BtLink(Listener l) { this.listener = l; }

    /** Projector role: listen for an incoming connection. */
    public static BtLink serve(Listener l) {
        final BtLink link = new BtLink(l);
        new Thread(new Runnable() { public void run() { link.runServer(); } }, "bt-serve").start();
        return link;
    }

    /** Controller role: connect to an already-paired device. */
    public static BtLink connect(final BluetoothDevice dev, Listener l) {
        final BtLink link = new BtLink(l);
        new Thread(new Runnable() { public void run() { link.runClient(dev); } }, "bt-conn").start();
        return link;
    }

    // ---- roles ------------------------------------------------------------

    private void runServer() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) { fail("no Bluetooth adapter"); return; }
            if (!a.isEnabled()) { fail("Bluetooth is off"); return; }
            diag("Listening for the controller (SPP)\u2026");
            server = a.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, UUID_SPP);
            BluetoothSocket s = server.accept();           // blocks until a phone connects
            try { server.close(); } catch (IOException ignore) {}
            server = null;
            diag("Phone connected \u2014 waiting for heartbeat\u2026");
            setup(s);
        } catch (IOException e) {
            fail("server: " + e.getMessage());
        }
    }

    /** Labels for every connect strategy we try, in order. Index matches makeSocket(). */
    private static final String[] STRATEGY = {
            "SDP service record (insecure)",
            "SDP service record (secure)",
            "direct channel 1 (insecure)",
            "direct channel 2 (insecure)",
            "direct channel 3 (insecure)",
    };

    private void runClient(BluetoothDevice dev) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { fail("no Bluetooth adapter"); return; }
        if (!a.isEnabled()) { fail("Bluetooth is off"); return; }
        a.cancelDiscovery();                               // discovery slows down connect()

        diag("Target: " + nameOf(dev) + "  [" + dev.getAddress() + "]");
        diag("Pairing bond: " + bondState(dev));
        if (dev.getBondState() != BluetoothDevice.BOND_BONDED)
            diag("WARNING: not paired in Android Bluetooth settings");

        String last = "no attempt made";
        // Two rounds. Before each we refresh the projector's SDP record, because a
        // stale cache (old app version / different channel) is the usual reason a
        // connect fails while the projector is clearly listening.
        for (int round = 0; round < 2 && running; round++) {
            diag(round == 0 ? "Refreshing service list (SDP)\u2026"
                            : "Retry round: refreshing SDP again\u2026");
            refreshSdp(dev);
            for (int i = 0; i < STRATEGY.length && running; i++) {
                diag("Trying " + STRATEGY[i] + "\u2026");
                BluetoothSocket s = makeSocket(dev, i);
                if (s == null) { diag("  \u2014 not available on this phone"); continue; }
                try {
                    a.cancelDiscovery();
                    s.connect();                           // blocks until connected or refused
                    diag("Socket OPEN via " + STRATEGY[i] + " \u2014 waiting for heartbeat\u2026");
                    setup(s);                              // returns only once the link closes
                    return;
                } catch (IOException e) {
                    last = STRATEGY[i] + ": " + e.getMessage();
                    diag("  \u2717 " + e.getMessage());
                    try { s.close(); } catch (IOException ignore) {}
                }
                if (!running) break;
                try { Thread.sleep(300); } catch (InterruptedException ie) { break; }
            }
        }
        fail("connect: " + last);
    }

    /** Build the socket for strategy i (see STRATEGY). Hidden-API channel sockets
     *  return null when the method isn't available. */
    private static BluetoothSocket makeSocket(BluetoothDevice dev, int i) {
        try {
            switch (i) {
                case 0: return dev.createInsecureRfcommSocketToServiceRecord(UUID_SPP);
                case 1: return dev.createRfcommSocketToServiceRecord(UUID_SPP);
                case 2: return channelSocket(dev, 1);
                case 3: return channelSocket(dev, 2);
                case 4: return channelSocket(dev, 3);
                default: return null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** Hidden-API SPP socket on a fixed channel — bypasses SDP lookup entirely,
     *  a last resort when the projector's service record can't be found. */
    private static BluetoothSocket channelSocket(BluetoothDevice dev, int ch) {
        try {
            return (BluetoothSocket) dev.getClass()
                    .getMethod("createInsecureRfcommSocket", int.class).invoke(dev, ch);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Ask the stack to re-read the peer's SDP records, then give it a moment to
     *  land (fetchUuidsWithSdp is asynchronous; we just wait briefly). */
    private void refreshSdp(BluetoothDevice dev) {
        try { dev.fetchUuidsWithSdp(); } catch (Throwable ignore) {}
        try { Thread.sleep(1500); } catch (InterruptedException ignore) {}
    }

    private static String bondState(BluetoothDevice d) {
        switch (d.getBondState()) {
            case BluetoothDevice.BOND_BONDED:  return "paired";
            case BluetoothDevice.BOND_BONDING: return "pairing\u2026";
            default:                           return "NOT paired";
        }
    }

    private static String nameOf(BluetoothDevice d) {
        String n = d.getName();
        return (n == null || n.isEmpty()) ? "(unnamed)" : n;
    }

    private void diag(final String m) {
        post(new Runnable() { public void run() { if (running) listener.onStatus(m); } });
    }

    // ---- shared pipe ------------------------------------------------------

    private void setup(BluetoothSocket s) {
        try {
            sock = s;
            out = s.getOutputStream();
            final String name = safeName(s);
            post(new Runnable() { public void run() { if (running) listener.onConnected(name); } });

            // Send a heartbeat right away so the peer confirms us within moments,
            // rather than waiting up to one HEARTBEAT_MS interval.
            outbox.offer(PING);

            // single writer thread drains the outbox
            new Thread(new Runnable() { public void run() { writeLoop(); } }, "bt-writer").start();

            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
            String line;
            boolean firstSeen = false;
            while (running && (line = r.readLine()) != null) {
                if (!firstSeen) {                              // first byte back => bidirectional link live
                    firstSeen = true;
                    post(new Runnable() { public void run() { if (running) listener.onReady(name); } });
                }
                if (PING.equals(line)) continue;               // keepalive — not protocol
                final String ln = line;
                post(new Runnable() { public void run() { if (running) listener.onLine(ln); } });
            }
            fail("remote closed");
        } catch (IOException e) {
            fail("io: " + e.getMessage());
        }
    }

    private void writeLoop() {
        try {
            while (running) {
                String line = outbox.poll(HEARTBEAT_MS, TimeUnit.MILLISECONDS);
                if (line == null) line = PING;                 // idle -> heartbeat to detect a dead peer
                if (POISON.equals(line)) break;
                OutputStream o = out;
                if (o == null) break;
                o.write((line + "\n").getBytes(UTF8));
                o.flush();
            }
        } catch (Exception e) {
            fail("writer: " + e.getMessage());
        }
    }

    /** Queue a line to send. Safe to call from any thread, including before connect. */
    public void send(String line) {
        if (!closed) outbox.offer(line);
    }

    public void close() { fail("closed by app"); }

    private void fail(final String why) {
        if (closed) return;
        closed = true;
        running = false;
        try { if (sock != null) sock.close(); } catch (IOException ignore) {}
        try { if (server != null) server.close(); } catch (IOException ignore) {}
        outbox.offer(POISON);
        post(new Runnable() { public void run() { listener.onClosed(why); } });
    }

    private void post(Runnable r) { ui.post(r); }

    private static String safeName(BluetoothSocket s) {
        try {
            BluetoothDevice d = s.getRemoteDevice();
            String n = d != null ? d.getName() : null;
            if (n != null && !n.isEmpty()) return n;
            return d != null ? d.getAddress() : "device";
        } catch (Exception e) {
            return "device";
        }
    }
}
