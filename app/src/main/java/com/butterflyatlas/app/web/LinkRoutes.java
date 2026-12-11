package com.butterflyatlas.app.web;

import com.butterflyatlas.app.links.DeveloperLinks;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.javalin.Javalin;
import io.javalin.http.Context;

/**
 * {@code POST /api/links/open} (meet-the-developer design §3): Settings → Meet the developer names a site
 * ({@code {"site": "github"}}) and its page opens in the device's default browser. The answer says whether it could be
 * opened, with the address to copy when it couldn't: {@code {"opened": false, "address": "https://…"}}. Any other name,
 * an address or a body without a name is 400 {@code unknown_link}, and nothing is opened.
 */
final class LinkRoutes {

    record Answer(boolean opened, String address) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OpenRequest(String site) {
    }

    private final DeveloperLinks links;

    LinkRoutes(DeveloperLinks links) {
        this.links = links;
    }

    void register(Javalin app) {
        app.post("/api/links/open", ctx -> {
            DeveloperLinks.Opened opened = links.open(requested(ctx))
                    .orElseThrow(() -> new ApiException(400, "unknown_link", "Butterfly Atlas doesn't know that link."));
            ctx.json(new Answer(opened.opened(), opened.address().toString()));
        });
    }

    /** The site named; null when the body is missing, is not JSON or names none. */
    private static String requested(Context ctx) {
        try {
            OpenRequest request = ctx.bodyAsClass(OpenRequest.class);
            return request == null ? null : request.site();
        } catch (Exception e) {
            return null;
        }
    }
}
