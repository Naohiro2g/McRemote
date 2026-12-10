package club.code2create.mcremote;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * TCP keepalive の socket オプション適用（DECISIONS 2026-11-13-02）。
 * 目安 5 分（idle 60s + interval 30s × 8 probes = 300s）で無応答ピアを回収し、
 * 非対応環境では {@code SO_KEEPALIVE=true} と OS 既定値を維持する。
 */
final class SocketKeepAlive {
    static final int KEEP_IDLE_SECONDS = 60;
    static final int KEEP_INTERVAL_SECONDS = 30;
    static final int KEEP_COUNT = 8;

    private SocketKeepAlive() {}

    static void configure(Socket socket) throws IOException {
        socket.setKeepAlive(true);
        applyOption(socket, "TCP_KEEPIDLE", KEEP_IDLE_SECONDS);
        applyOption(socket, "TCP_KEEPINTERVAL", KEEP_INTERVAL_SECONDS);
        applyOption(socket, "TCP_KEEPCOUNT", KEEP_COUNT);
    }

    static void logStartupStatus(Logger logger) {
        List<String> applied = new ArrayList<>();
        List<String> fallback = new ArrayList<>();
        try (Socket probe = new Socket()) {
            probe.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            probe.setKeepAlive(true);
            probeOption(probe, "TCP_KEEPIDLE", KEEP_IDLE_SECONDS, applied, fallback);
            probeOption(probe, "TCP_KEEPINTERVAL", KEEP_INTERVAL_SECONDS, applied, fallback);
            probeOption(probe, "TCP_KEEPCOUNT", KEEP_COUNT, applied, fallback);
        } catch (IOException | RuntimeException e) {
            logger.info("TCP keepalive: SO_KEEPALIVE=true, using OS defaults (probe failed: "
                    + e.getClass().getSimpleName() + ")");
            return;
        }
        if (fallback.isEmpty()) {
            logger.info("TCP keepalive: SO_KEEPALIVE=true, TCP_KEEPIDLE=" + KEEP_IDLE_SECONDS
                    + "s, TCP_KEEPINTERVAL=" + KEEP_INTERVAL_SECONDS + "s, TCP_KEEPCOUNT=" + KEEP_COUNT);
        } else {
            logger.info("TCP keepalive: SO_KEEPALIVE=true, using OS defaults for unsupported options "
                    + fallback + " (applied=" + applied + ")");
        }
    }

    private static void probeOption(
            Socket socket,
            String name,
            int targetValue,
            List<String> applied,
            List<String> fallback
    ) {
        if (!applyOption(socket, name, targetValue)) {
            fallback.add(name);
            return;
        }
        Integer actual = readOption(socket, name);
        if (actual != null && actual == targetValue) {
            applied.add(name + "=" + actual);
        } else {
            fallback.add(name);
        }
    }

    @SuppressWarnings("unchecked")
    static boolean applyOption(Socket socket, String name, int value) {
        try {
            Class<?> options = Class.forName("jdk.net.ExtendedSocketOptions");
            SocketOption<Integer> option = (SocketOption<Integer>) options.getField(name).get(null);
            Set<SocketOption<?>> supported = socket.supportedOptions();
            if (supported != null && supported.contains(option)) {
                socket.setOption(option, value);
                return true;
            }
            return false;
        } catch (ReflectiveOperationException | IOException | RuntimeException unsupported) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    static Integer readOption(Socket socket, String name) {
        try {
            Class<?> options = Class.forName("jdk.net.ExtendedSocketOptions");
            SocketOption<Integer> option = (SocketOption<Integer>) options.getField(name).get(null);
            Set<SocketOption<?>> supported = socket.supportedOptions();
            return (supported != null && supported.contains(option)) ? socket.getOption(option) : null;
        } catch (ReflectiveOperationException | IOException | RuntimeException unsupported) {
            return null;
        }
    }
}
