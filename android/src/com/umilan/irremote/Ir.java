package com.umilan.irremote;

import android.content.Context;
import android.hardware.ConsumerIrManager;

import java.util.ArrayList;

/** Shared IR helpers: emitter access + protocol encoders. */
class Ir {

    static final int CARRIER_HZ = 38000;

    static ConsumerIrManager mgr(Context c) {
        return (ConsumerIrManager) c.getSystemService(Context.CONSUMER_IR_SERVICE);
    }

    static boolean has(Context c) {
        ConsumerIrManager m = mgr(c);
        return m != null && m.hasIrEmitter();
    }

    /** Fire a pattern (microsecond on/off durations, first slot ON). Returns false if no emitter. */
    static boolean transmit(Context c, int freq, int[] pattern) {
        ConsumerIrManager m = mgr(c);
        if (m == null || !m.hasIrEmitter()) return false;
        m.transmit(freq, pattern);
        return true;
    }

    /** Standard NEC: 9ms/4.5ms lead, 32 bits LSB-first (addr, ~addr, cmd, ~cmd), 560us stop. */
    static int[] nec(int address, int command) {
        int data = (address & 0xFF)
                | ((~address & 0xFF) << 8)
                | ((command & 0xFF) << 16)
                | ((~command & 0xFF) << 24);
        ArrayList<Integer> p = new ArrayList<>();
        p.add(9000);
        p.add(4500);
        for (int i = 0; i < 32; i++) {
            boolean bit = ((data >> i) & 1) == 1;
            p.add(560);
            p.add(bit ? 1690 : 560);
        }
        p.add(560);
        return toArray(p);
    }

    /**
     * NEC "extended": 16-bit address sent as-is (no complement), then cmd + ~cmd.
     * Many generic Chinese remotes use this instead of plain NEC.
     */
    static int[] necExt(int address16, int command) {
        int data = (address16 & 0xFFFF)
                | ((command & 0xFF) << 16)
                | ((~command & 0xFF) << 24);
        ArrayList<Integer> p = new ArrayList<>();
        p.add(9000);
        p.add(4500);
        for (int i = 0; i < 32; i++) {
            boolean bit = ((data >> i) & 1) == 1;
            p.add(560);
            p.add(bit ? 1690 : 560);
        }
        p.add(560);
        return toArray(p);
    }

    private static int[] toArray(ArrayList<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }
}
