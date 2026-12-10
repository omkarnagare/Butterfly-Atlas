package com.butterflyatlas.app.web;

import com.butterflyatlas.app.AtlasServer;
import com.butterflyatlas.app.library.LibraryHolder;
import com.butterflyatlas.app.testing.TestBundles;
import com.butterflyatlas.app.testing.TestImages;
import com.butterflyatlas.app.testing.TestServices;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The placement of custom species over HTTP (custom species in their families, contract §6): what is pending, Apply with
 * the new genera's places and its refusals, Later, and {@code /api/status}'s placement.
 */
class PlacementApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path home;

    private final HttpClient http = HttpClient.newHttpClient();
    private AtlasServices services;
    private AtlasServer server;
    private final LibraryHolder holder = new LibraryHolder();

    /** An unplaced library: Neptis sankara (U1, Nymphalidae) under Custom additions, with a photo. */
    @BeforeEach
    void start() throws Exception {
        services = TestServices.configured(home, holder);
        server = AtlasServer.start(0, services);
        TestBundles.addLegacyCustom(holder.library().database(), "U1", "Neptis sankara", null, "A1");
        services.updates().recount();
        HttpResponse<String> photo = http.send(HttpRequest.newBuilder(server.baseUri().resolve("api/taxa/U1/photos"))
                .timeout(Duration.ofSeconds(20)).header("Origin", "http://127.0.0.1:" + server.port())
                .header("Content-Type", "image/jpeg").POST(HttpRequest.BodyPublishers.ofByteArray(TestImages.jpeg(40, 30, 1)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(photo.statusCode()).as(photo.body()).isEqualTo(200);
    }

    @AfterEach
    void stop() {
        server.close();
        services.updates().close();
        services.thumbnails().close();
        services.placeNotes().close(); // its count may still be reading the library (Windows can't delete an open file)
        http.close();
    }

    private HttpResponse<String> send(String method, String path, String json) throws Exception {
        return send(method, path, json, true);
    }

    private HttpResponse<String> send(String method, String path, String json, boolean origin) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(server.baseUri().resolve(path)).timeout(Duration.ofSeconds(20));
        if (origin) {
            request.header("Origin", "http://127.0.0.1:" + server.port());
        }
        if (json != null) {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void answers(HttpResponse<String> response, int status, String body) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).isEqualTo(body);
    }

    private static void refused(HttpResponse<String> response, int status, String code, String message) throws Exception {
        answers(response, status, "{\"error\":{\"code\":" + JSON.writeValueAsString(code) + ",\"message\":"
                + JSON.writeValueAsString(message) + "}}");
    }

    private static JsonNode json(HttpResponse<String> response, int status) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }

    @Test
    void thePendingPlacementIsAppliedAndAnsweredAsTheContractSays() throws Exception {
        answers(send("GET", "api/placement", null), 200, "{\"state\":\"pending\",\"later\":false,\"species\":1,\"photos\":1,"
                + "\"newGenera\":[{\"genus\":\"Neptis\",\"family\":{\"id\":\"A1\",\"name\":\"Nymphalidae\","
                + "\"common\":\"Brush-footed Butterflies\"},\"species\":[{\"id\":\"U1\",\"name\":\"Neptis sankara\","
                + "\"common\":null}]}]}");
        assertThat(json(send("GET", "api/status", null), 200).get("placement").toString())
                .isEqualTo("{\"pending\":true,\"later\":false,\"species\":1}");
        answers(send("POST", "api/placement/later", "{}"), 204, "");
        assertThat(json(send("GET", "api/status", null), 200).at("/placement/later").asBoolean()).isTrue();

        refused(send("POST", "api/placement/apply", "{\"genera\":[]}"), 400, "place_needed",
                "Choose the family for the new genus Neptis.");
        refused(send("POST", "api/placement/apply", "{\"genera\":[{\"genus\":\"Neptis\",\"familyId\":\"A1\","
                + "\"subfamilyId\":\"A10\",\"tribeId\":null}]}"), 400, "bad_place", "That subfamily is not in Nymphalidae.");
        assertThat(send("POST", "api/placement/apply", "{\"genera\":[]}", false).statusCode()).isEqualTo(403);

        JsonNode update = json(send("POST", "api/placement/apply", "{\"genera\":[{\"genus\":\"Neptis\",\"familyId\":\"A1\","
                + "\"subfamilyId\":\"A2\",\"tribeId\":null}]}"), 202);
        assertThat(update.get("kind").asText()).isEqualTo("place");
        assertThat(services.updates().awaitIdle(Duration.ofSeconds(30))).isTrue();

        JsonNode done = json(send("GET", "api/update", null), 200);
        assertThat(done.get("state").asText()).isEqualTo("done");
        assertThat(done.at("/result/placed").toString()).isEqualTo("{\"species\":1,\"newGenera\":[{\"genus\":{\"id\":\"U2\","
                + "\"name\":\"Neptis\",\"common\":null},\"under\":[{\"id\":\"A1\",\"rank\":\"family\",\"name\":\"Nymphalidae\","
                + "\"common\":\"Brush-footed Butterflies\"},{\"id\":\"A2\",\"rank\":\"subfamily\",\"name\":\"Danainae\","
                + "\"common\":\"Milkweed Butterflies\"}]}]}");
        for (String field : new String[] {"genusGone", "foldedIn", "genusClash", "subspeciesToRename"}) {
            assertThat(done.at("/result/" + field).toString()).as(field).isEqualTo("[]");
        }
        assertThat(json(send("GET", "api/placement", null), 200).get("state").asText()).isEqualTo("done");
        assertThat(json(send("GET", "api/status", null), 200).get("placement").toString())
                .isEqualTo("{\"pending\":false,\"later\":true,\"species\":0}");
        assertThat(json(send("GET", "api/taxa/U1", null), 200).get("folder").asText())
                .isEqualTo("images/Nymphalidae/Danainae/Neptis/Neptis_sankara_[U1]/");
        refused(send("POST", "api/placement/apply", "{\"genera\":[]}"), 409, "nothing_to_place",
                "Your custom species are already in their genera.");
    }
}
