package kh.sms.jobs;

/**
 * 업로드 파일 바이러스 검사.
 * Scans an uploaded file for viruses before it is stored (RISK-022).
 *
 * <p>Servers use ClamAV ({@link ClamdScanner}); the developer PC uses {@link #NONE}. A file that is found infected
 * is refused with {@code FILE_REJECTED}; when the scanner cannot answer, the upload is refused as "busy, try
 * again" ({@code SERVICE_UNAVAILABLE}) — a file is never stored unscanned on a server that is meant to scan.
 */
// req: RISK-022, NFR-SEC-INPUT, A.12 FILE_REJECTED
public interface VirusScanner {

    /**
     * 검사 결과.
     * Result of a scan.
     *
     * @param clean     {@code true} when nothing was found
     * @param signature name of what was found (e.g. {@code Eicar-Test-Signature}), {@code null} when clean
     */
    record Verdict(boolean clean, String signature) {

        /** Nothing found. */
        public static final Verdict CLEAN = new Verdict(true, null);

        /**
         * 감염.
         * Infected.
         *
         * @param signature what was found
         * @return the verdict
         */
        public static Verdict infected(String signature) {
            return new Verdict(false, signature);
        }
    }

    /**
     * 스캐너가 응답하지 못함.
     * The scanner could not give an answer (not reachable, timeout, scanner error).
     */
    final class ScannerUnavailableException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /**
         * 생성자.
         * Creates the exception.
         *
         * @param message what went wrong
         * @param cause   cause, may be {@code null}
         */
        public ScannerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** No scanning (developer PC, tests): every file is clean. */
    VirusScanner NONE = content -> Verdict.CLEAN;

    /**
     * 파일 검사.
     * Scans the content.
     *
     * @param content file bytes
     * @return the verdict
     * @throws ScannerUnavailableException when the scanner cannot answer
     */
    Verdict scan(byte[] content);
}
