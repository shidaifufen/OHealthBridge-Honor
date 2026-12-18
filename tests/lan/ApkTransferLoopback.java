package dev.ohealth.watchlocal;

import dev.ohealth.transfer.ApkTransfer;

import java.io.*;
import java.net.InetAddress;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;

/** Exercises the receive implementation over genuine TLS, with no Android system services. */
public final class ApkTransferLoopback {
    public static void main(String[] args) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        char[] password = "fixture-only".toCharArray();
        try (FileInputStream file = new FileInputStream(args[0])) { keys.load(file, password); }
        X509Certificate certificate = (X509Certificate) keys.getCertificate("watch");
        File root = new File(args[1]);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            byte[] first = new byte[]{1, 2, 3}, second = new byte[]{4, 5};
            File success = new File(root, "success");
            try (WatchLanReceiver receiver = open(keys, password, certificate)) {
                Future<List<File>> received = executor.submit(() -> receiver.receive(success, file -> true));
                check(ApkTransfer.normalizeCode(receiver.code.toUpperCase().replaceFirst("(.{8})", "$1-"))
                        .equals(receiver.code), "code formatting");
                String wrongPin = other(receiver.code, 0);
                try (SSLSocket link = connect(receiver, wrongPin)) {
                    link.startHandshake();
                    throw new AssertionError("Wrong certificate pin");
                } catch (SSLHandshakeException expected) {}
                try (SSLSocket link = connect(receiver, receiver.code)) {
                    check(!authorize(link, other(receiver.code, ApkTransfer.PIN_LENGTH)), "wrong token refused");
                }
                check(!success.exists(), "failed identity and authorization create no queue");
                try (SSLSocket link = connect(receiver, receiver.code)) {
                    check(authorize(link, receiver.code), "correct token");
                    DataOutputStream out = new DataOutputStream(link.getOutputStream());
                    out.writeInt(2);
                    write(out, first);
                    write(out, second);
                    out.flush();
                    DataInputStream ack = new DataInputStream(link.getInputStream());
                    check(ack.readBoolean() && !ack.readUTF().isEmpty(), "acknowledged batch");
                }
                List<File> files = received.get(10, TimeUnit.SECONDS);
                check(files.size() == 2 && Arrays.equals(first, Files.readAllBytes(files.get(0).toPath()))
                        && Arrays.equals(second, Files.readAllBytes(files.get(1).toPath())), "identical file bytes");
                check(success.list().length == 2, "staging files removed");
            }
            File interrupted = new File(root, "interrupted");
            try (WatchLanReceiver receiver = open(keys, password, certificate)) {
                Future<List<File>> received = executor.submit(() -> receiver.receive(interrupted, file -> true));
                try (SSLSocket link = connect(receiver, receiver.code)) {
                    check(authorize(link, receiver.code), "authorized incomplete upload");
                    DataOutputStream out = new DataOutputStream(link.getOutputStream());
                    out.writeInt(2);
                    write(out, first);
                    out.writeUTF("example.apk");
                    out.writeLong(1024);
                    out.write(second);
                    out.flush();
                }
                rejected(received);
                check(interrupted.list().length == 0, "interrupted batch leaves no files");
            }
            File invalid = new File(root, "invalid");
            try (WatchLanReceiver receiver = open(keys, password, certificate)) {
                Future<List<File>> received = executor.submit(() -> receiver.receive(invalid, file -> false));
                try (SSLSocket link = connect(receiver, receiver.code)) {
                    check(authorize(link, receiver.code), "authorized invalid upload");
                    DataOutputStream out = new DataOutputStream(link.getOutputStream());
                    out.writeInt(1);
                    write(out, first);
                    out.flush();
                    DataInputStream ack = new DataInputStream(link.getInputStream());
                    check(!ack.readBoolean(), "invalid APK refused");
                }
                rejected(received);
                check(invalid.list().length == 0, "invalid archive leaves no files");
            }
            try (WatchLanReceiver receiver = open(keys, password, certificate)) {
                Future<List<File>> received = executor.submit(() -> receiver.receive(root, file -> true));
                receiver.close();
                rejected(received);
            }
        } finally { executor.shutdownNow(); }
        System.out.println("APK LAN TLS loopback passed: certificate pin, wrong code, batch, disconnect, invalid file, cancel");
    }

    private static WatchLanReceiver open(KeyStore keys, char[] password, X509Certificate cert) throws Exception {
        return new WatchLanReceiver(InetAddress.getLoopbackAddress(), 0,
                (java.security.PrivateKey) keys.getKey("watch", password), cert);
    }

    private static SSLSocket connect(WatchLanReceiver receiver, String code) throws Exception {
        SSLSocket socket = (SSLSocket) ApkTransfer.clientContext(code.substring(0, ApkTransfer.PIN_LENGTH))
                .getSocketFactory().createSocket(InetAddress.getLoopbackAddress(), receiver.port());
        socket.setSoTimeout(10000);
        return socket;
    }

    private static boolean authorize(SSLSocket link, String code) throws IOException {
        DataOutputStream out = new DataOutputStream(link.getOutputStream());
        out.writeInt(ApkTransfer.MAGIC);
        out.writeUTF(code.substring(ApkTransfer.PIN_LENGTH));
        out.flush();
        return new DataInputStream(link.getInputStream()).readBoolean();
    }

    private static void write(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeUTF("example.apk");
        out.writeLong(bytes.length);
        ApkTransfer.copy(new ByteArrayInputStream(bytes), out, bytes.length);
    }

    private static String other(String code, int index) {
        return code.substring(0, index) + (code.charAt(index) == '0' ? '1' : '0') + code.substring(index + 1);
    }

    private static void rejected(Future<List<File>> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
            throw new AssertionError("Unexpected successful batch");
        } catch (ExecutionException expected) {
            check(expected.getCause() instanceof IOException, "socket or validation reports failure");
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
