package dev.ohealth.watchlocal;

import dev.ohealth.transfer.ApkTransfer;

import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.net.ssl.*;

final class WatchLanReceiver implements Closeable {
    interface Validator { boolean isApk(File file); }

    private static final String ALIAS = "ohealth-watch-install-tls-ec";
    private final SSLServerSocket listener;
    private final String token;
    final String code;
    private SSLSocket client;
    private boolean closed;

    static WatchLanReceiver open(InetAddress address) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            android.security.keystore.KeyGenParameterSpec spec =
                    new android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                            android.security.keystore.KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                            .setDigests("NONE", "SHA-256", "SHA-384", "SHA-512")
                            .build();
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            generator.initialize(spec);
            generator.generateKeyPair();
        }
        X509Certificate cert = (X509Certificate) store.getCertificate(ALIAS);
        PrivateKey key = (PrivateKey) store.getKey(ALIAS, null);
        return new WatchLanReceiver(address, ApkTransfer.PORT, key, cert);
    }

    WatchLanReceiver(InetAddress address, int port, PrivateKey key, X509Certificate cert) throws Exception {
        String algorithm = cert.getPublicKey().getAlgorithm();
        X509KeyManager serverKey = new X509KeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, java.net.Socket socket) { return null; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) {
                return algorithm.equals(type) ? new String[]{ALIAS} : null;
            }
            @Override public String chooseServerAlias(String type, Principal[] issuers, java.net.Socket socket) {
                return algorithm.equals(type) ? ALIAS : null;
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{cert} : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key : null; }
        };
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(new KeyManager[]{serverKey}, null, null);
        byte[] random = new byte[ApkTransfer.TOKEN_LENGTH / 2];
        new SecureRandom().nextBytes(random);
        token = ApkTransfer.hex(random, random.length);
        code = ApkTransfer.fingerprint(cert) + token;
        SSLServerSocket socket = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(address, port));
            socket.setSoTimeout(120000);
            listener = socket;
        } catch (IOException failure) {
            socket.close();
            throw failure;
        }
    }

    int port() { return listener.getLocalPort(); }

    List<File> receive(File directory, Validator validator) throws IOException {
        for (int attempt = 0; attempt < 5; attempt++) {
            try (SSLSocket socket = (SSLSocket) listener.accept()) {
                synchronized (this) {
                    if (closed) throw new IOException("接收已结束");
                    client = socket;
                }
                socket.setSoTimeout(5000);
                DataInputStream in;
                DataOutputStream out;
                try {
                    socket.startHandshake();
                    in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                    out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                    if (!ApkTransfer.authenticate(in, out, token)) continue;
                } catch (SSLHandshakeException rejected) {
                    java.util.logging.Logger.getLogger("WatchApkReceive")
                            .log(java.util.logging.Level.INFO, "TLS connection rejected: " + rejected.getMessage());
                    continue;
                } catch (IOException invalidClient) {
                    continue;
                }
                socket.setSoTimeout(30000);
                List<File> result;
                try {
                    result = readFiles(in, directory, validator);
                } catch (IOException error) {
                    out.writeBoolean(false);
                    out.writeUTF(error.getMessage() == null ? "接收失败" : error.getMessage());
                    out.flush();
                    throw error;
                }
                out.writeBoolean(true);
                out.writeUTF("已接收");
                out.flush();
                return result;
            } finally {
                synchronized (this) { client = null; }
            }
        }
        throw new IOException("尝试次数过多，请生成新的投送码");
    }

    private static List<File> readFiles(DataInputStream in, File directory, Validator validator) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建接收目录");
        int count = in.readInt();
        if (count < 1 || count > ApkTransfer.MAX_FILES) throw new IOException("文件数量无效");
        List<File> staged = new ArrayList<>(), ready = new ArrayList<>();
        long remaining = ApkTransfer.MAX_BYTES;
        boolean completed = false;
        try {
            for (int i = 0; i < count; i++) {
                if (in.readUTF().length() > 120) throw new IOException("文件名过长");
                long length = in.readLong();
                if (length <= 0 || length > remaining) throw new IOException("文件超过投送大小上限");
                remaining -= length;
                if (directory.getUsableSpace() < length) throw new IOException("手表存储空间不足");
                File file = File.createTempFile("incoming-", ".apk", directory);
                staged.add(file);
                try (FileOutputStream out = new FileOutputStream(file)) { ApkTransfer.copy(in, out, length); }
                if (!validator.isApk(file)) throw new IOException("手表无法识别其中一个 APK");
            }
            for (File file : staged) {
                File target = new File(directory, UUID.randomUUID() + ".apk");
                if (!file.renameTo(target)) throw new IOException("手表无法保存接收的 APK");
                ready.add(target);
            }
            completed = true;
            return ready;
        } finally {
            for (File file : staged) file.delete();
            if (!completed) for (File file : ready) file.delete();
        }
    }

    @Override public synchronized void close() throws IOException {
        closed = true;
        try { listener.close(); }
        finally { if (client != null) client.close(); }
    }
}
