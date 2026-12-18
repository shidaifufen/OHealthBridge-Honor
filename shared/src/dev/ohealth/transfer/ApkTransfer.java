package dev.ohealth.transfer;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Common framing and TLS identity for a single explicitly enabled LAN transfer. */
public final class ApkTransfer {
    public static final int PORT = 48732, MAX_FILES = 20;
    public static final long MAX_BYTES = 512L * 1024 * 1024;
    public static final int MAGIC = 0x4f484131; // OHA1
    public static final int PIN_LENGTH = 16, TOKEN_LENGTH = 8;

    public static String hex(byte[] bytes, int count) {
        StringBuilder result = new StringBuilder(count * 2);
        for (int i = 0; i < count; i++) {
            result.append(Character.forDigit((bytes[i] & 255) >>> 4, 16));
            result.append(Character.forDigit(bytes[i] & 15, 16));
        }
        return result.toString();
    }

    public static String fingerprint(X509Certificate cert) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()), PIN_LENGTH / 2);
    }

    public static boolean equal(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                b.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    public static String normalizeCode(String raw) {
        String code = raw.replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT);
        if (!code.matches("[a-f0-9]{" + (PIN_LENGTH + TOKEN_LENGTH) + "}"))
            throw new IllegalArgumentException("请输入手表页面显示的 24 位投送码");
        return code;
    }

    public static SSLContext clientContext(String pin) throws Exception {
        TrustManager trust = new X509TrustManager() {
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            @Override public void checkClientTrusted(X509Certificate[] certs, String type) throws CertificateException {
                throw new CertificateException("Unexpected TLS client certificate");
            }
            @Override public void checkServerTrusted(X509Certificate[] certs, String type) throws CertificateException {
                try {
                    if (certs != null && certs.length > 0 &&
                            equal(pin, fingerprint(certs[0]))) return;
                } catch (Exception error) {
                    throw new CertificateException("Unable to identify watch", error);
                }
                throw new CertificateException("Watch fingerprint does not match");
            }
        };
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{trust}, null);
        return tls;
    }

    public static boolean authenticate(DataInputStream in, DataOutputStream out, String expected) throws IOException {
        if (in.readInt() != MAGIC) return false;
        boolean accepted = equal(in.readUTF(), expected);
        out.writeBoolean(accepted);
        out.flush();
        return accepted;
    }

    public static void copy(InputStream in, OutputStream out, long length) throws IOException {
        if (length < 1 || length > MAX_BYTES) throw new IOException("APK 文件大小无效");
        byte[] buffer = new byte[65536];
        for (long left = length; left > 0;) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            int read = in.read(buffer, 0, (int) Math.min(left, buffer.length));
            if (read < 0) throw new EOFException("APK 文件传输中断");
            out.write(buffer, 0, read);
            left -= read;
        }
    }

    private ApkTransfer() {}
}
