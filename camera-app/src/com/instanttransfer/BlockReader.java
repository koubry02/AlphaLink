package com.instanttransfer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Reads a file ahead of the sender in large blocks on its own thread. On the camera every read
 * goes through a FUSE layer whose cost is per call, so a few big sequential reads beat thousands
 * of small ones by a wide margin. Recent blocks stay in memory for resends.
 */
final class BlockReader {
    static final int BLOCK = 256 * 1024;
    private static final int SLOTS = 16;  // 4 MB in total
    private static final int AHEAD = 8;   // blocks read ahead of the sender; the rest stay behind for resends

    private final RandomAccessFile raf;
    private final RandomAccessFile direct; // for the rare resend older than what is kept
    private final long size;
    private final int blocks;
    private final byte[][] slot = new byte[SLOTS][];
    private final int[] slotBlock = new int[SLOTS];
    private int need = 0;                   // block the sender is at
    private int readUpTo = -1;              // last block the read-ahead finished
    private volatile boolean closed = false;
    private IOException failure;
    private final Thread thread;

    BlockReader(File file) throws IOException {
        raf = new RandomAccessFile(file, "r");
        direct = new RandomAccessFile(file, "r");
        size = raf.length();
        blocks = (int) ((size + BLOCK - 1) / BLOCK);
        for (int i = 0; i < SLOTS; i++) { slot[i] = new byte[BLOCK]; slotBlock[i] = -1; }
        thread = new Thread(new Runnable() {
            public void run() {
                readLoop();
            }
        }, "alx-read");
        thread.start();
    }

    long size() {
        return size;
    }

    private void readLoop() {
        try {
            for (int b = 0; b < blocks && !closed; b++) {
                synchronized (this) {
                    while (!closed && b > need + AHEAD) wait();
                    if (closed) return;
                }
                int len = (int) Math.min(BLOCK, size - (long) b * BLOCK);
                int s = b % SLOTS;
                byte[] buf;
                synchronized (this) { buf = slot[s]; slotBlock[s] = -1; } // the slot is being refilled
                raf.seek((long) b * BLOCK);
                raf.readFully(buf, 0, len);
                synchronized (this) {
                    slotBlock[s] = b;
                    readUpTo = b;
                    notifyAll();
                }
            }
        } catch (InterruptedException e) {
            // closing
        } catch (IOException e) {
            synchronized (this) {
                failure = e;
                notifyAll();
            }
        }
    }

    /** Copies len bytes at pos into dst. Blocks only while the read-ahead catches up. */
    void read(long pos, byte[] dst, int len) throws IOException {
        int off = 0;
        while (off < len) {
            long p = pos + off;
            int b = (int) (p / BLOCK), in = (int) (p % BLOCK);
            int n = Math.min(len - off, BLOCK - in);
            if (!copy(b, in, dst, off, n)) {
                synchronized (direct) { // fell out of the window: read it directly
                    direct.seek(p);
                    direct.readFully(dst, off, n);
                }
            }
            off += n;
        }
    }

    private synchronized boolean copy(int b, int in, byte[] dst, int off, int n) throws IOException {
        if (b > need) {
            need = b;
            notifyAll();
        }
        int s = b % SLOTS;
        while (slotBlock[s] != b) {
            if (failure != null) throw failure;
            if (closed) throw new IOException("closed");
            if (b <= readUpTo) return false; // read once already and since replaced: too old
            try {
                wait(200);
            } catch (InterruptedException e) {
                throw new IOException("interrupted");
            }
        }
        System.arraycopy(slot[s], in, dst, off, n);
        return true;
    }

    void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        thread.interrupt();
        try { raf.close(); } catch (IOException ignored) {}
        try { direct.close(); } catch (IOException ignored) {}
    }
}
