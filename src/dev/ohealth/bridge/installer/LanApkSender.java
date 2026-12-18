package dev.ohealth.bridge.installer;

import dev.ohealth.transfer.ApkTransfer;
import java.io.*;
import java.net.InetSocketAddress;
import java.util.List;
import javax.net.ssl.SSLSocket;

final class LanApkSender implements Closeable {
    static final class FileEntry {
        final File file;
        final String label;

        FileEntry(File file, String label) {
            this.file = file;
            this.label = label;
        }
    }

    private SSLSocket socket;
    private boolean closed;

    void send(InstallTarget address, String code, List<FileEntry> files) throws Exception {
        try (SSLSocket link = (SSLSocket) ApkTransfer.clientContext(code.substring(0, ApkTransfer.PIN_LENGTH))
                .getSocketFactory().createSocket()) {
            synchronized (this) {
                if (closed) throw new InterruptedIOException();
                socket = link;
            }
            link.connect(new InetSocketAddress(address.host, address.port), 6000);
            link.setSoTimeout(25000);
            link.startHandshake();
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(link.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(link.getInputStream()));
            out.writeInt(ApkTransfer.MAGIC);
            out.writeUTF(code.substring(ApkTransfer.PIN_LENGTH));
            out.flush();
            if (!in.readBoolean()) throw new IOException("手表未接受投送码，请核对当前投送码");

            out.writeInt(files.size());
            for (FileEntry item : files) {
                out.writeUTF(item.label.length() <= 120 ? item.label : item.label.substring(0, 120));
                out.writeLong(item.file.length());
                try (FileInputStream input = new FileInputStream(item.file)) {
                    ApkTransfer.copy(input, out, item.file.length());
                }
            }
            out.flush();
            boolean accepted = in.readBoolean();
            String response = in.readUTF();
            if (!accepted) throw new IOException(response);
        } finally {
            synchronized (this) { socket = null; }
        }
    }

    @Override public synchronized void close() throws IOException {
        closed = true;
        if (socket != null) socket.close();
    }
}
