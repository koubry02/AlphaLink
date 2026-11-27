package com.instanttransfer.phone;

import android.content.Intent;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.os.Parcelable;

import java.nio.charset.Charset;

/**
 * Reads the camera's Wi-Fi credentials from Sony's NFC tag.
 * The tag holds an NDEF record of MIME type application/x-sony-pmm whose payload contains the
 * DIRECT-xxxx SSID and the WPA2 password, each preceded by a length byte.
 */
public final class SonyNfc {
    public static final String MIME = "application/x-sony-pmm";

    public static class Credentials {
        public final String ssid;
        public final String password;

        Credentials(String ssid, String password) {
            this.ssid = ssid;
            this.password = password;
        }
    }

    private SonyNfc() {}

    /** Parses an NFC intent. Does tag I/O, so call it off the main thread. */
    public static Credentials fromIntent(Intent intent) {
        Parcelable[] raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        if (raw != null) {
            for (Parcelable p : raw) {
                Credentials c = fromMessage((NdefMessage) p);
                if (c != null)
                    return c;
            }
        }
        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag == null)
            return null;
        Ndef ndef = Ndef.get(tag);
        if (ndef == null)
            return null;
        try {
            ndef.connect();
            NdefMessage m = ndef.getNdefMessage();
            return m == null ? null : fromMessage(m);
        } catch (Exception e) {
            return null;
        } finally {
            try { ndef.close(); } catch (Exception ignored) {}
        }
    }

    public static Credentials fromMessage(NdefMessage m) {
        for (NdefRecord r : m.getRecords()) {
            if (r.getTnf() != NdefRecord.TNF_MIME_MEDIA)
                continue;
            String type = new String(r.getType(), Charset.forName("US-ASCII"));
            if (!MIME.equalsIgnoreCase(type))
                continue;
            Credentials c = parsePayload(r.getPayload());
            if (c != null)
                return c;
        }
        return null;
    }

    /** Visible for testing. */
    public static Credentials parsePayload(byte[] p) {
        // Find the SSID by its "DIRECT-" prefix; the byte in front of it is its length.
        byte[] marker = "DIRECT-".getBytes(Charset.forName("US-ASCII"));
        int at = indexOf(p, marker);
        if (at > 0) {
            int ssidLen = p[at - 1] & 0xFF;
            if (ssidLen >= marker.length && at + ssidLen <= p.length) {
                String ssid = ascii(p, at, ssidLen);
                // Password: a length byte shortly after the SSID, followed by that many printable bytes.
                int from = at + ssidLen;
                for (int i = from; i < Math.min(p.length, from + 8); i++) {
                    int len = p[i] & 0xFF;
                    if (len >= 8 && len <= 63 && i + 1 + len <= p.length && printable(p, i + 1, len))
                        return new Credentials(ssid, ascii(p, i + 1, len));
                }
            }
        }
        // Fallback: fixed layout seen on Sony tags (SSID length at offset 8, password length 3 bytes after the SSID).
        try {
            int ssidLen = p[8] & 0xFF;
            String ssid = ascii(p, 9, ssidLen);
            int pwAt = 9 + ssidLen + 3;
            int pwLen = p[pwAt] & 0xFF;
            String pw = ascii(p, pwAt + 1, pwLen);
            if (ssid.length() > 0 && pw.length() >= 8)
                return new Credentials(ssid, pw);
        } catch (Exception ignored) {}
        return null;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++)
                if (hay[i + j] != needle[j])
                    continue outer;
            return i;
        }
        return -1;
    }

    private static boolean printable(byte[] b, int off, int len) {
        for (int i = off; i < off + len; i++)
            if (b[i] < 0x20 || b[i] > 0x7E)
                return false;
        return true;
    }

    private static String ascii(byte[] b, int off, int len) {
        return new String(b, off, len, Charset.forName("US-ASCII"));
    }
}
