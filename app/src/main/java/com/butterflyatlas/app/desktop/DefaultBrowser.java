package com.butterflyatlas.app.desktop;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Opens an address in the device's default browser (meet-the-developer design §3), never in the app's own window: Java's
 * own browse first (macOS, Windows, and Linux where it works); on Linux, when that is missing or fails,
 * {@code xdg-open <address>}, which counts as opened when it exits with 0 or is still running after {@link #WAIT}.
 */
public final class DefaultBrowser {

    /** How long {@code xdg-open} is given to say it failed. */
    static final Duration WAIT = Duration.ofSeconds(5);

    /** Runs a program; its exit code, or empty when it is still running after {@code wait}. */
    @FunctionalInterface
    interface Runner {
        Optional<Integer> run(List<String> command, Duration wait) throws IOException;
    }

    private final boolean linux;
    private final Predicate<URI> browse;
    private final Runner runner;

    DefaultBrowser(String osName, Predicate<URI> browse, Runner runner) {
        this.linux = osName.toLowerCase(Locale.ROOT).contains("linux");
        this.browse = browse;
        this.runner = runner;
    }

    /** This device's default browser. */
    public static DefaultBrowser system() {
        return new DefaultBrowser(System.getProperty("os.name", ""), DefaultBrowser::browse, DefaultBrowser::run);
    }

    /** True when the default browser was asked to open {@code address}. */
    public boolean open(URI address) {
        if (browse.test(address)) {
            return true;
        }
        if (!linux) {
            return false;
        }
        try {
            return runner.run(List.of("xdg-open", address.toString()), WAIT).map(code -> code == 0).orElse(true);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Java's own browse: false when this device has none (no desktop, headless) or it failed. */
    public static boolean browse(URI address) {
        if (GraphicsEnvironment.isHeadless() || !Desktop.isDesktopSupported()
                || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            return false;
        }
        try {
            Desktop.getDesktop().browse(address);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static Optional<Integer> run(List<String> command, Duration wait) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return process.waitFor(wait.toMillis(), TimeUnit.MILLISECONDS) ? Optional.of(process.exitValue()) : Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
