package kh.sms.shared.pdf;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.Optional;

/**
 * 작업자 프로세스를 "덤프 불가"로 표시한다 (Linux).
 * Marks this process non-dumpable on Linux ({@code prctl(PR_SET_DUMPABLE, 0)}).
 *
 * <p>Chromium runs as the worker's own user. Without its sandbox (N-05), a renderer exploit could read the worker's
 * secrets (database password, column key, storage keys) from {@code /proc/<worker>/environ} or its memory, even though
 * Chromium itself gets a clean environment (SEC-03). A non-dumpable process's {@code /proc} files belong to root and
 * other processes of the same user can neither read them nor attach to it, so the child can no longer reach the
 * parent's secrets (re-review N3-04). Chromium is a new program and gets its own, normal setting.
 *
 * <p>Side effects: no core dumps, and {@code jcmd}/{@code jstack} from inside the container cannot attach. The JVM's
 * own heap dump on OutOfMemoryError still works.
 */
// req: N-05 (release re-review), re-review N3-04, SEC-03, ADR-009 #3
public final class NonDumpable {

    private static final int PR_GET_DUMPABLE = 3;
    private static final int PR_SET_DUMPABLE = 4;

    private NonDumpable() {
    }

    /**
     * Linux 인지.
     * Whether this JVM runs on Linux, the only system where this applies.
     *
     * @return {@code true} on Linux
     */
    public static boolean supported() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux");
    }

    /**
     * 프로세스를 덤프 불가로 표시한다.
     * Marks this process non-dumpable.
     *
     * @return {@code true} when the process is non-dumpable afterwards; {@code false} off Linux or on failure
     */
    public static boolean apply() {
        if (!supported()) {
            return false;
        }
        try {
            int rc = (int) prctl().invokeExact(PR_SET_DUMPABLE, 0L, 0L, 0L, 0L);
            return rc == 0 && current().orElse(-1) == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 현재 값 (0 = 덤프 불가, 1 = 보통).
     * The current setting: 0 non-dumpable, 1 normal.
     *
     * @return the setting, empty off Linux or when it cannot be read
     */
    public static Optional<Integer> current() {
        if (!supported()) {
            return Optional.empty();
        }
        try {
            return Optional.of((int) prctl().invokeExact(PR_GET_DUMPABLE, 0L, 0L, 0L, 0L));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    /** {@code int prctl(int option, ...)}: variadic after the first argument. */
    private static MethodHandle prctl() {
        Linker linker = Linker.nativeLinker();
        MemorySegment symbol = linker.defaultLookup().find("prctl").orElseThrow();
        return linker.downcallHandle(symbol,
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                Linker.Option.firstVariadicArg(1));
    }
}
