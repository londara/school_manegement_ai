package kh.sms.jobs;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * ClamAV 데몬(clamd) 클라이언트 — INSTREAM 명령.
 * Client for the ClamAV daemon (clamd) using its {@code INSTREAM} command over TCP.
 *
 * <p>Protocol: send {@code zINSTREAM\0}, then the file in chunks (4-byte big-endian length + bytes), then a zero
 * length. clamd answers {@code stream: OK}, {@code stream: <signature> FOUND}, or {@code ... ERROR}
 * (e.g. {@code INSTREAM size limit exceeded}). One connection per scan; uploads are at most 10 MB.
 */
// req: RISK-022, NFR-SEC-INPUT
public final class ClamdScanner implements VirusScanner {

    private static final int CHUNK = 64 * 1024;
    private static final int MAX_REPLY = 1024;

    private final String host;
    private final int port;
    private final int timeoutMillis;

    /**
     * 생성자.
     * Creates the client.
     *
     * @param host    clamd host
     * @param port    clamd port
     * @param timeout connect and read timeout
     */
    public ClamdScanner(String host, int port, Duration timeout) {
        this.host = host;
        this.port = port;
        this.timeoutMillis = (int) Math.min(Integer.MAX_VALUE, Math.max(1, timeout.toMillis()));
    }

    @Override
    public Verdict scan(byte[] content) {
        String reply;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            socket.setSoTimeout(timeoutMillis);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int at = 0; at < content.length; at += CHUNK) {
                int n = Math.min(CHUNK, content.length - at);
                out.writeInt(n);
                out.write(content, at, n);
            }
            out.writeInt(0);
            out.flush();
            reply = readReply(socket.getInputStream());
        } catch (IOException e) {
            throw new ScannerUnavailableException("clamd not reachable at " + host + ":" + port, e);
        }
        return parse(reply);
    }

    /**
     * clamd 응답 해석.
     * Reads clamd's answer.
     *
     * @param reply the reply without the trailing NUL
     * @return the verdict
     * @throws ScannerUnavailableException on an error or unknown reply
     */
    static Verdict parse(String reply) {
        String r = reply.strip();
        if (r.endsWith(": OK")) {
            return Verdict.CLEAN;
        }
        if (r.endsWith(" FOUND")) {
            int colon = r.indexOf(": ");
            String signature = r.substring(colon < 0 ? 0 : colon + 2, r.length() - " FOUND".length()).strip();
            return Verdict.infected(signature.isEmpty() ? "unknown" : signature);
        }
        throw new ScannerUnavailableException("clamd answered: " + r, null);
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != 0 && buffer.size() < MAX_REPLY) {
            buffer.write(b);
        }
        return buffer.toString(StandardCharsets.US_ASCII);
    }
}
