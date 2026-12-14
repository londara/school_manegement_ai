package kh.sms.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code Idempotency-Key} 처리: 같은 키의 재시도는 첫 결과를 다시 돌려준다.
 * Handles {@code Idempotency-Key}: a retry with the same key returns the first result instead of doing the
 * work twice (weak mobile internet, ADR-007 #5).
 *
 * <ul>
 *   <li>same key, same request, finished → replay the stored response ({@code Idempotent-Replayed: true})</li>
 *   <li>same key, still running → {@code REQUEST_IN_PROGRESS}</li>
 *   <li>same key, different request → {@code IDEMPOTENCY_KEY_REUSED}</li>
 * </ul>
 * Keys live 1 h, scoped to the user: the app retries within seconds (`withRetry`, 4 tries), and a short life keeps
 * stored answers with phone numbers and emails out of Redis sooner (review N-09; ADR-007 #5 amended). 5xx responses are not stored so the client can retry.
 * Database unique constraints remain the final guard.
 */
// req: API §8, ADR-007 #5, TC-004-02, N-09
public class IdempotencyFilter extends OncePerRequestFilter {

    /** Request header. */
    public static final String HEADER = "Idempotency-Key";
    /** Response header on replays. */
    public static final String REPLAYED = "Idempotent-Replayed";

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9-]{8,100}$");
    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    /** How long a key and its stored answer live (N-09: was 24 h). */
    static final Duration TTL = Duration.ofHours(1);
    private static final int MAX_BODY = 1024 * 1024;
    /** JSON field of answers that are never stored for a replay. */
    private static final String SECRET_FIELD = "\"temporaryPassword\"";

    /** Stored state of a key. */
    record Stored(String state, String hash, int status, String contentType, String body) {
    }

    private final FastStore store;
    private final ProblemWriter problems;
    private final JsonMapper json;

    /**
     * 생성자.
     * Creates the filter.
     *
     * @param store    key-value store
     * @param problems error writer
     * @param json     JSON mapper
     */
    public IdempotencyFilter(FastStore store, ProblemWriter problems, JsonMapper json) {
        this.store = store;
        this.problems = problems;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getHeader(HEADER) == null || !METHODS.contains(request.getMethod())
                || (request.getContentType() != null && request.getContentType().startsWith("multipart/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER);
        if (!KEY.matcher(key).matches()) {
            problems.write(request, response, ErrorCode.INVALID_REQUEST, Map.of(), Map.of());
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            problems.write(request, response, ErrorCode.INVALID_REQUEST, Map.of(), Map.of());
            return;
        }
        String owner = CurrentUsers.find().map(u -> "u" + u.userId()).orElse("ip" + request.getRemoteAddr());
        String storeKey = "idem:" + owner + ":" + key;
        String hash = sha256(request.getMethod() + " " + request.getRequestURI() + "?"
                + request.getQueryString() + "\n" + new String(body, StandardCharsets.UTF_8));

        Stored running = new Stored("RUNNING", hash, 0, null, null);
        if (!store.putIfAbsent(storeKey, json.writeValueAsString(running), TTL)) {
            handleExisting(request, response, storeKey, hash);
            return;
        }

        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
        boolean completed = false;
        try {
            chain.doFilter(new CachedBodyRequest(request, body), wrapped);
            completed = true;
        } finally {
            int status = wrapped.getStatus();
            if (completed && status < 500) {
                // An answer with a temporary password (users, staff, parent and student logins): keep the key so a
                // repeat cannot do the work twice, but never keep the password in the store (release review MJ-02).
                boolean secret = new String(wrapped.getContentAsByteArray(), StandardCharsets.UTF_8)
                        .contains(SECRET_FIELD);
                Stored done = new Stored("DONE", hash, status, wrapped.getContentType(),
                        secret ? null : Base64.getEncoder().encodeToString(wrapped.getContentAsByteArray()));
                store.put(storeKey, json.writeValueAsString(done), TTL);
            } else {
                store.delete(storeKey);
            }
            wrapped.copyBodyToResponse();
        }
    }

    private void handleExisting(HttpServletRequest request, HttpServletResponse response, String storeKey,
            String hash) throws IOException {
        Optional<Stored> existing = store.get(storeKey).map(v -> json.readValue(v, Stored.class));
        if (existing.isEmpty()) {
            problems.write(request, response, ErrorCode.REQUEST_IN_PROGRESS, Map.of(), Map.of());
            return;
        }
        Stored s = existing.get();
        if (!s.hash().equals(hash)) {
            problems.write(request, response, ErrorCode.IDEMPOTENCY_KEY_REUSED, Map.of(), Map.of());
        } else if (!"DONE".equals(s.state())) {
            problems.write(request, response, ErrorCode.REQUEST_IN_PROGRESS, Map.of(), Map.of());
        } else if (s.body() == null) {
            problems.write(request, response, ErrorCode.REQUEST_ALREADY_DONE, Map.of(), Map.of());
        } else {
            response.setStatus(s.status());
            if (s.contentType() != null) {
                response.setContentType(s.contentType());
            }
            response.setHeader(REPLAYED, "true");
            response.getOutputStream().write(Base64.getDecoder().decode(s.body()));
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 이미 읽은 본문을 다시 제공하는 요청. Request that serves an already-read body again. */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
