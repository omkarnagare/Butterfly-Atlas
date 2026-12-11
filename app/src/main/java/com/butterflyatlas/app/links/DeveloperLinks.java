package com.butterflyatlas.app.links;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The developer's four profile pages for Settings → Meet the developer (meet-the-developer design M6, §3). The page names
 * a site and this opens the address kept here, so the app never opens an address a page sent it.
 */
public final class DeveloperLinks {

    /** The sites by name, in the order Settings shows them. */
    public static final Map<String, URI> SITES;

    static {
        Map<String, URI> sites = new LinkedHashMap<>();
        sites.put("github", URI.create("https://github.com/omkarnagare"));
        sites.put("linkedin", URI.create("https://in.linkedin.com/in/omkar-nagare-aa8ba266"));
        sites.put("instagram", URI.create("https://www.instagram.com/wearenaturalists/"));
        sites.put("facebook", URI.create("https://www.facebook.com/omkar.nagare"));
        SITES = Collections.unmodifiableMap(sites);
    }

    /** Whether the default browser was asked to open it, and the address (shown to copy when it wasn't). */
    public record Opened(boolean opened, URI address) {
    }

    private final Predicate<URI> browser;

    /** With what opens an address in the default browser (true when it could). */
    public DeveloperLinks(Predicate<URI> browser) {
        this.browser = browser;
    }

    /** Opens the named site's page; empty, with nothing opened, for any other name. */
    public Optional<Opened> open(String site) {
        URI address = site == null ? null : SITES.get(site);
        if (address == null) {
            return Optional.empty();
        }
        return Optional.of(new Opened(browser.test(address), address));
    }
}
