package com.instanttransfer;

import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * Wraps an APK in Sony's app package format (.spk), the only thing the camera's own installer
 * (ScalarAInstaller) opens. An .spk is "1spk", a key offset, an RSA-wrapped AES key, then the APK
 * in 1 MiB blocks, each AES-128-ECB encrypted with PKCS#7 padding.
 *
 * The header (with the wrapped key from a Sony store package) and the AES key it unwraps to come
 * from OpenMemories App Store's SpkWriter and Sony-PMCA-RE's spk module, both by ma1co, MIT licence.
 */
final class Spk {
    private Spk() {}

    private static final int BLOCK = 0x100000;

    /** "1spk", key offset 0, key size 256, then the wrapped key from TouchLessShutter100.1.spk. */
    private static final String HEADER =
            "MXNwawAAAAAAAQAAfik1FCXsgsYe8dc2r63CgJZqLa3VP/7j1V5givrUOVGFOhvp42JlsFweQ0WsSRnWye9OAh9Yv4Xk"
          + "hRw8sr0UQW0mFSYpZSMllmS+isJHf3vW0cFiryhsZaf1ehgA5InPJPxY+wQfKeoQP1/KPrmWuq+O6iz9ZDG7dl3O2BEL"
          + "NB220xPcQKgqbiE0Jy46o8dXC4DV0ddTPy788/8KAPkWkYR0FwBdqEH9KQasfgdn+vu7Hn6g4cdoKKzmb91ElQZgnMYE"
          + "yKvxHZQUp8spbZOEGzoGLAXlo/NAVW3CXmwORnRmJC/0M8wgDvnynZu99iJyEu9AvEPLdLHfAr4xU6M0og==";
    /** The AES key the header unwraps to with the installer's public key. */
    private static final String KEY = "wwGv0i3bpMCQ7KRiWOS/sQ==";

    /** Writes {@code apk} as an .spk to {@code spk}. */
    static void write(File apk, File spk) throws Exception {
        Cipher aes = Cipher.getInstance("AES/ECB/PKCS5Padding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Base64.decode(KEY, Base64.DEFAULT), "AES"));
        InputStream in = new FileInputStream(apk);
        OutputStream out = new FileOutputStream(spk);
        try {
            out.write(Base64.decode(HEADER, Base64.DEFAULT));
            byte[] block = new byte[BLOCK];
            while (true) {
                int fill = 0, n;
                while (fill < BLOCK && (n = in.read(block, fill, BLOCK - fill)) > 0) fill += n;
                if (fill == 0) break;
                out.write(aes.doFinal(block, 0, fill));
                if (fill < BLOCK) break;
            }
        } finally {
            in.close();
            out.close();
        }
    }
}
