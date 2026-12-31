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
        void onConnected(String remoteName);
        void onLine(String line);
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
            server = a.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, UUID_SPP);
            BluetoothSocket s = server.accept();           // blocks until a phone connects
            try { server.close(); } catch (IOException ignore) {}
            server = null;
            setup(s);
        } catch (IOException e) {
            fail("server: " + e.getMessage());
        }
    }

    private void runClient(BluetoothDevice dev) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a != null) a.cancelDiscovery();                // discovery slows down connect()
        String last = "failed";
        // A couple of attempts: cheap projector firmware often rejects the first
        // SDP-based connect after a freeze, but accepts a retry or the direct
        // channel-1 fallback.
        for (int attempt = 0; attempt < 3 && running; attempt++) {
            try {
                BluetoothSocket s = dev.createInsecureRfcommSocketToServiceRecord(UUID_SPP);
                s.connect();                               // blocks
                setup(s);                                  // returns only once the link closes
                return;
            } catch (IOException e) {
                last = e.getMessage();
                BluetoothSocket fb = fallbackSocket(dev);  // hidden createInsecureRfcommSocket(1)
                if (fb != null) {
                    try { fb.connect(); setup(fb); return; }
                    catch (IOException e2) { last = "fallback: " + e2.getMessage();
                        try { fb.close(); } catch (IOException ignore) {} }
                }
            }
            if (!running) break;
            try { Thread.sleep(500); } catch (InterruptedException ie) { break; }
        }
        fail("connect: " + last);
    }

    /** Hidden-API SPP socket on channel 1 — a last-resort path when SDP lookup
     *  flakes out on cheap firmware. Returns null if the method isn't available. */
    private static BluetoothSocket fallbackSocket(BluetoothDevice dev) {
        try {
            return (BluetoothSocket) dev.getClass()
                    .getMethod("createInsecureRfcommSocket", int.class).invoke(dev, 1);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---- shared pipe ------------------------------------------------------

    private void setup(BluetoothSocket s) {
        try {
            sock = s;
            out = s.getOutputStream();
            final String name = safeName(s);
            post(new Runnable() { public void run() { if (running) listener.onConnected(name); } });

            // single writer thread drains the outbox
            new Thread(new Runnable() { public void run() { writeLoop(); } }, "bt-writer").start();

            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), UTF8));
            String line;
            while (running && (line = r.readLine()) != null) {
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
