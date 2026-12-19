package club.code2create.mcremote;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Runtime-toggled diagnostic logging, bounded rate windows, log sanitization,
 * and quiet 30s pre-hello/input summary counters. Never writes settings to config.
 */
final class DiagnosticLog {
    static final int DEFAULT_MINUTES = 120;
    static final int MIN_MINUTES = 1;
    static final int MAX_MINUTES = 1440;
    static final long RATE_WINDOW_NANOS = 10_000_000_000L;
    static final int MAX_LOGS_PER_WINDOW = 5;

    private static final Pattern TOKEN_PATTERN = Pattern.compile("mcr[ls]_[A-Za-z0-9_-]+");

    enum PreHelloReason {
        IP_BANNED, MALFORMED_LINE, EXPECTED_HELLO, PAIR_INVALID, PROTOCOL_REQUIRED,
        PROTOCOL_MISMATCH, AUTH_REQUIRED, CREDENTIAL_STORE_UNAVAILABLE, TOKEN_REJECTED,
        PERMISSION_DENIED, TOO_MANY_SESSIONS, INVALID_BUILD, UNKNOWN_DIMENSION
    }

    record Status(boolean enabled, long remainingMinutes) {}

    static final class RateWindow {
        record AllowResult(boolean allowed, long priorSuppressed) {}

        private long windowStartNanos;
        private int countInWindow;
        private long suppressed;
        private boolean initialized;

        synchronized AllowResult tryAcquire(long nowNanos) {
            if (!initialized || nowNanos - windowStartNanos >= RATE_WINDOW_NANOS) {
                long prior = suppressed;
                suppressed = 0L;
                windowStartNanos = nowNanos;
                countInWindow = 1;
                initialized = true;
                return new AllowResult(true, prior);
            }
            if (countInWindow < MAX_LOGS_PER_WINDOW) {
                long prior = suppressed;
                suppressed = 0L;
                countInWindow++;
                return new AllowResult(true, prior);
            }
            suppressed++;
            return new AllowResult(false, 0L);
        }

        synchronized long drainSuppressed() {
            long prior = suppressed;
            suppressed = 0L;
            return prior;
        }

        synchronized void reset() {
            windowStartNanos = 0L;
            countInWindow = 0;
            suppressed = 0L;
            initialized = false;
        }
    }

    private final Logger logger;
    private final LongSupplier nanoClock;
    private final RateWindow preHelloDiagWindow = new RateWindow();
    private final EnumMap<PreHelloReason, Long> preHelloRejected = new EnumMap<>(PreHelloReason.class);
    private long postHelloMalformed;
    private boolean summaryChanged;
    private boolean enabled;
    private long expiresAtNanos;

    DiagnosticLog() {
        this(Logger.getLogger("McRemote"), System::nanoTime);
    }

    DiagnosticLog(Logger logger, LongSupplier nanoClock) {
        this.logger = logger;
        this.nanoClock = nanoClock;
    }

    synchronized Status enable(int minutes, String actor) {
        if (minutes < MIN_MINUTES || minutes > MAX_MINUTES) {
            throw new IllegalArgumentException("minutes must be between " + MIN_MINUTES + " and " + MAX_MINUTES);
        }
        enabled = true;
        expiresAtNanos = nanoClock.getAsLong() + minutes * 60_000_000_000L;
        preHelloDiagWindow.reset();
        logger.info("Diagnostic logging enabled by " + sanitize(actor, 64) + " for " + minutes + "m (auto-off).");
        return new Status(true, minutes);
    }

    synchronized void disable(String actor) {
        boolean wasEnabled = checkEnabledLocked();
        enabled = false;
        expiresAtNanos = 0L;
        long dropped = preHelloDiagWindow.drainSuppressed();
        logger.info("Diagnostic logging disabled by " + sanitize(actor, 64)
                + (wasEnabled ? "." : " (already off).") + suppressedSuffix(dropped));
    }

    synchronized Status status() {
        if (!checkEnabledLocked()) {
            return new Status(false, 0L);
        }
        long remainingNanos = expiresAtNanos - nanoClock.getAsLong();
        long mins = Math.max(1L, (remainingNanos + 59_999_999_999L) / 60_000_000_000L);
        return new Status(true, mins);
    }

    synchronized boolean isEnabled() {
        return checkEnabledLocked();
    }

    private boolean checkEnabledLocked() {
        if (!enabled) {
            return false;
        }
        if (nanoClock.getAsLong() - expiresAtNanos >= 0) {
            enabled = false;
            expiresAtNanos = 0L;
            long dropped = preHelloDiagWindow.drainSuppressed();
            logger.info("Diagnostic logging auto-disabled after timeout." + suppressedSuffix(dropped));
            return false;
        }
        return true;
    }

    void recordIpBanned(Socket socket) {
        synchronized (this) {
            preHelloRejected.merge(PreHelloReason.IP_BANNED, 1L, Long::sum);
            summaryChanged = true;
        }
        if (isEnabled()) {
            RateWindow.AllowResult allow = preHelloDiagWindow.tryAcquire(nanoClock.getAsLong());
            if (allow.allowed()) {
                logger.info("[diag] pre_hello_rejected: remote=" + formatRemote(socket)
                        + " reason=ip_banned" + suppressedSuffix(allow.priorSuppressed()));
            }
        }
    }

    void recordPreHelloReject(PreHelloReason category, String sessionTag, String wireReason, String detail) {
        synchronized (this) {
            preHelloRejected.merge(category, 1L, Long::sum);
            summaryChanged = true;
        }
        if (isEnabled()) {
            RateWindow.AllowResult allow = preHelloDiagWindow.tryAcquire(nanoClock.getAsLong());
            if (allow.allowed()) {
                String detailPart = (detail == null || detail.isEmpty()) ? "" : " " + sanitize(detail, 120);
                logger.info("[diag] pre_hello_rejected: " + sessionTag
                        + " reason=" + sanitize(wireReason, 48)
                        + detailPart
                        + suppressedSuffix(allow.priorSuppressed()));
            }
        }
    }

    void recordPostHelloMalformed(String sessionTag, RateWindow sessionDiagWindow, String rawLine) {
        synchronized (this) {
            postHelloMalformed++;
            summaryChanged = true;
        }
        if (isEnabled()) {
            RateWindow.AllowResult allow = sessionDiagWindow.tryAcquire(nanoClock.getAsLong());
            if (allow.allowed()) {
                logger.info("[diag] malformed_line: " + sessionTag
                        + " snippet=\"" + sanitize(rawLine, 80) + "\""
                        + suppressedSuffix(allow.priorSuppressed()));
            }
        }
    }

    void recordAuthenticatedRpcError(
            String sessionTag,
            RateWindow sessionDiagWindow,
            String method,
            int code,
            String reason,
            Map<String, Object> extraData
    ) {
        if ("backpressure".equals(reason) || !isEnabled()) {
            return;
        }
        RateWindow.AllowResult allow = sessionDiagWindow.tryAcquire(nanoClock.getAsLong());
        if (!allow.allowed()) {
            return;
        }
        String dataPart = (extraData == null || extraData.isEmpty())
                ? ""
                : " data=" + sanitize(extraData.toString(), 160);
        logger.info("[diag] rpc_error: " + sessionTag
                + " method=" + sanitize(method != null ? method : "unknown", 64)
                + " code=" + code
                + " reason=" + sanitize(reason, 64)
                + dataPart
                + suppressedSuffix(allow.priorSuppressed()));
    }

    void logChatPost(String sessionTag, RateWindow sessionChatWindow, String message) {
        RateWindow.AllowResult allow = sessionChatWindow.tryAcquire(nanoClock.getAsLong());
        if (!allow.allowed()) {
            return;
        }
        logger.info("[chat.post] " + sessionTag
                + " message=\"" + sanitize(message, 120) + "\""
                + suppressedSuffix(allow.priorSuppressed()));
    }

    synchronized String drainSummary() {
        checkEnabledLocked();
        if (!summaryChanged) {
            return null;
        }
        String summary = "Pre-hello/input rejections: pre_hello=" + preHelloRejected
                + (postHelloMalformed > 0 ? " post_hello_malformed=" + postHelloMalformed : "");
        preHelloRejected.clear();
        postHelloMalformed = 0L;
        summaryChanged = false;
        return summary;
    }

    static String formatRemote(Socket socket) {
        if (socket == null) {
            return "unknown";
        }
        SocketAddress addr = socket.getRemoteSocketAddress();
        if (addr instanceof InetSocketAddress isa) {
            String host = isa.getAddress() != null ? isa.getAddress().getHostAddress() : isa.getHostString();
            return sanitize(host, 64) + ":" + isa.getPort();
        }
        return addr != null ? sanitize(addr.toString(), 64) : "unknown";
    }

    static String formatEpoch(UUID epoch) {
        return epoch == null ? "none" : epoch.toString().substring(0, 8);
    }

    static String sanitize(String raw, int maxCodePoints) {
        if (raw == null) {
            return "null";
        }
        String redacted = TOKEN_PATTERN.matcher(raw).replaceAll("[REDACTED_TOKEN]");
        StringBuilder sb = new StringBuilder(Math.min(redacted.length(), maxCodePoints));
        int count = 0;
        int i = 0;
        while (i < redacted.length() && count < maxCodePoints) {
            int cp = redacted.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n') {
                sb.append("\\n");
            } else if (cp == '\r') {
                sb.append("\\r");
            } else if (cp == '\t') {
                sb.append("\\t");
            } else if (Character.isISOControl(cp)) {
                sb.append('?');
            } else {
                sb.appendCodePoint(cp);
            }
            count++;
        }
        if (i < redacted.length()) {
            sb.append("...");
        }
        return sb.toString();
    }

    static String suppressedSuffix(long count) {
        return count > 0 ? " (+" + count + " suppressed)" : "";
    }
}
