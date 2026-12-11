package com.butterflyatlas.app.links;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The four profile links of Settings → Meet the developer, opened by name only (meet-the-developer design M6, §3). */
class DeveloperLinksTest {

    private final List<URI> opened = new ArrayList<>();

    private DeveloperLinks links(boolean works) {
        return new DeveloperLinks(uri -> {
            opened.add(uri);
            return works;
        });
    }

    @Test
    void theFourNamesAndTheirAddresses() {
        assertThat(DeveloperLinks.SITES).containsExactly(
                Map.entry("github", URI.create("https://github.com/omkarnagare")),
                Map.entry("linkedin", URI.create("https://in.linkedin.com/in/omkar-nagare-aa8ba266")),
                Map.entry("instagram", URI.create("https://www.instagram.com/wearenaturalists/")),
                Map.entry("facebook", URI.create("https://www.facebook.com/omkar.nagare")));
    }

    @Test
    void opensTheAddressOfTheNamedSite() {
        DeveloperLinks links = links(true);

        for (String site : DeveloperLinks.SITES.keySet()) {
            assertThat(links.open(site)).hasValue(new DeveloperLinks.Opened(true, DeveloperLinks.SITES.get(site)));
        }
        assertThat(opened).containsExactlyElementsOf(DeveloperLinks.SITES.values());
    }

    @Test
    void saysWhenTheBrowserCouldNotBeOpened() {
        assertThat(links(false).open("instagram"))
                .hasValue(new DeveloperLinks.Opened(false, URI.create("https://www.instagram.com/wearenaturalists/")));
    }

    @Test
    void anythingButTheFourNamesOpensNothing() {
        DeveloperLinks links = links(true);

        for (String site : new String[] {null, "", "GitHub", " github", "twitter", "https://example.com/", "file:///etc/passwd"}) {
            assertThat(links.open(site)).as(String.valueOf(site)).isEmpty();
        }
        assertThat(opened).isEmpty();
    }
}
