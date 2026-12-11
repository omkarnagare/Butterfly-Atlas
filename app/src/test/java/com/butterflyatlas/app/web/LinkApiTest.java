package com.butterflyatlas.app.web;

import com.butterflyatlas.app.AtlasServer;
import com.butterflyatlas.app.links.DeveloperLinks;
import com.butterflyatlas.app.testing.RawHttp;
import com.butterflyatlas.app.testing.TestServices;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code POST /api/links/open}: Settings → Meet the developer's links, by name only (meet-the-developer design §3). */
class LinkApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path home;

    private final List<URI> opened = new ArrayList<>();
    private boolean browserWorks = true;
    private AtlasServices services;
    private AtlasServer server;

    @BeforeEach
    void start() {
        services = TestServices.withLinks(TestServices.unconfigured(home), new DeveloperLinks(uri -> {
            opened.add(uri);
            return browserWorks;
        }));
        server = AtlasServer.start(0, services);
    }

    @AfterEach
    void stop() {
        server.close();
        services.exports().close();
        services.thumbnails().close();
    }

    private RawHttp.Response open(String body) throws Exception {
        return RawHttp.send(server.port(), "POST", "/api/links/open",
                Map.of("Origin", "http://127.0.0.1:" + server.port(), "Content-Type", "application/json"), body);
    }

    private void assertUnknown(RawHttp.Response response) throws Exception {
        assertThat(response.status()).as(response.body()).isEqualTo(400);
        JsonNode error = JSON.readTree(response.body()).get("error");
        assertThat(error.get("code").asText()).isEqualTo("unknown_link");
        assertThat(error.get("message").asText()).isEqualTo("Butterfly Atlas doesn't know that link.");
    }

    @Test
    void opensTheNamedSiteAndAnswersItsAddress() throws Exception {
        RawHttp.Response response = open("{\"site\":\"github\"}");

        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"opened\":true,\"address\":\"https://github.com/omkarnagare\"}");
        assertThat(opened).containsExactly(URI.create("https://github.com/omkarnagare"));
    }

    @Test
    void saysWhenTheBrowserCouldNotBeOpened() throws Exception {
        browserWorks = false;

        RawHttp.Response response = open("{\"site\":\"facebook\"}");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"opened\":false,\"address\":\"https://www.facebook.com/omkar.nagare\"}");
    }

    @Test
    void anyOtherNameOrAnAddressIsRefusedAndOpensNothing() throws Exception {
        assertUnknown(open("{\"site\":\"twitter\"}"));
        assertUnknown(open("{\"site\":\"https://example.com/\"}"));
        assertUnknown(open("{\"site\":\"GitHub\"}"));
        assertUnknown(open("{}"));
        assertUnknown(open("not json"));
        assertUnknown(open("{\"site\":[\"github\"]}"));

        assertThat(opened).isEmpty();
    }

    @Test
    void anotherSiteCannotOpenOne() throws Exception {
        RawHttp.Response response = RawHttp.send(server.port(), "POST", "/api/links/open",
                Map.of("Origin", "https://example.com", "Content-Type", "application/json"), "{\"site\":\"github\"}");

        assertThat(response.status()).isEqualTo(403);
        assertThat(opened).isEmpty();
    }
}
