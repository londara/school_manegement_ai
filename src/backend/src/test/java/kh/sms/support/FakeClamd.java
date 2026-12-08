package kh.sms.support;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 테스트용 ClamAV 데몬 — INSTREAM 프로토콜만.
 * A tiny clamd for tests: speaks the real {@code INSTREAM} protocol and reports the EICAR test file as
 * {@code Eicar-Test-Signature FOUND}, anything else as {@code OK} (or {@code reply} when set).
 *
 * <p>The EICAR string is built at runtime from Base64 so that no source or class file contains it — a
 * developer's antivirus would otherwise quarantine the test files.
 */
// req: RISK-022 (tests)
public final class FakeClamd implements AutoCloseable {

    /** The EICAR antivirus test file (harmless; every scanner reports it). */
    public static final byte[] EICAR = Base64.getDecoder().decode(
            "WDVPIVAlQEFQWzRcUFpYNTQoUF4pN0NDKTd9JEVJQ0FSLVNUQU5EQVJELUFOVElWSVJVUy1URVNULUZJTEUhJEgrSCo=");

    private final ServerSocket server;
    private final Thread loop;
    /** Number of scans answered. */
    public final AtomicInteger scans = new AtomicInteger();
    /** Bytes of the last stream received. */
    public volatile byte[] lastStream = new byte[0];
    /** Fixed answer instead of OK / FOUND, e.g. {@code "INSTREAM size limit exceeded. ERROR"}. */
    public volatile String reply;

    /**
     * 시작.
     * Starts listening on a free port of 127.0.0.1.
     *
     * @throws IOException when no port is free
     */
    public FakeClamd() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        loop = Thread.ofVirtual().start(this::serve);
    }

    /**
     * 포트.
     * The port.
     *
     * @return port number
     */
    public int port() {
        return server.getLocalPort();
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                answer(socket);
            } catch (IOException e) {
                // closed or client gone
            }
        }
    }

    private void answer(Socket socket) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        byte[] command = new byte["zINSTREAM\0".length()];
        in.readFully(command);
        if (!"zINSTREAM\0".equals(new String(command, StandardCharsets.US_ASCII))) {
            return;
        }
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        int n;
        while ((n = in.readInt()) > 0) {
            byte[] chunk = new byte[n];
            in.readFully(chunk);
            stream.write(chunk);
        }
        lastStream = stream.toByteArray();
        String answer = reply != null ? reply
                : contains(lastStream, EICAR) ? "stream: Eicar-Test-Signature FOUND" : "stream: OK";
        scans.incrementAndGet();                 // before answering: the client returns as soon as it reads the reply
        OutputStream out = socket.getOutputStream();
        out.write((answer + "\0").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void close() throws IOException {
        server.close();
        loop.interrupt();
    }
}
