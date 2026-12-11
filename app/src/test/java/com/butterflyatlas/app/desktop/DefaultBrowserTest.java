package com.butterflyatlas.app.desktop;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Opening an address in the device's default browser (meet-the-developer design §3). */
class DefaultBrowserTest {

    private static final URI PAGE = URI.create("https://github.com/omkarnagare");

    private final List<URI> browsed = new ArrayList<>();
    private final List<List<String>> ran = new ArrayList<>();
    private final List<Duration> waits = new ArrayList<>();

    private DefaultBrowser browser(String os, boolean browseWorks, DefaultBrowser.Runner runner) {
        return new DefaultBrowser(os, uri -> {
            browsed.add(uri);
            return browseWorks;
        }, (command, wait) -> {
            ran.add(command);
            waits.add(wait);
            return runner.run(command, wait);
        });
    }

    @Test
    void javasOwnBrowseIsUsedFirstOnEverySystem() {
        for (String os : List.of("Mac OS X", "Windows 11", "Linux")) {
            assertThat(browser(os, true, (c, w) -> Optional.of(0)).open(PAGE)).as(os).isTrue();
        }
        assertThat(browsed).containsExactly(PAGE, PAGE, PAGE);
        assertThat(ran).isEmpty();
    }

    @Test
    void onLinuxXdgOpenTakesOverWhenBrowseFails() {
        assertThat(browser("Linux", false, (c, w) -> Optional.of(0)).open(PAGE)).isTrue();

        assertThat(ran).containsExactly(List.of("xdg-open", "https://github.com/omkarnagare"));
        assertThat(waits).containsExactly(DefaultBrowser.WAIT);
    }

    @Test
    void xdgOpenStillRunningAfterTheWaitCountsAsOpened() {
        assertThat(browser("Linux", false, (c, w) -> Optional.empty()).open(PAGE)).isTrue();
    }

    @Test
    void xdgOpenThatFailsOrIsMissingMeansNotOpened() {
        assertThat(browser("Linux", false, (c, w) -> Optional.of(3)).open(PAGE)).isFalse();
        assertThat(browser("Linux", false, (c, w) -> {
            throw new IOException("Cannot run program \"xdg-open\"");
        }).open(PAGE)).isFalse();
    }

    @Test
    void macOsAndWindowsHaveNoFallback() {
        assertThat(browser("Mac OS X", false, (c, w) -> Optional.of(0)).open(PAGE)).isFalse();
        assertThat(browser("Windows 10", false, (c, w) -> Optional.of(0)).open(PAGE)).isFalse();

        assertThat(ran).isEmpty();
    }
}
