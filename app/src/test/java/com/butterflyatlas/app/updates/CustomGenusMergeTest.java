package com.butterflyatlas.app.updates;

import com.butterflyatlas.app.photos.Photo;
import com.butterflyatlas.app.testing.TestBundles;
import com.butterflyatlas.app.testing.UpdateBundles;
import com.butterflyatlas.app.updates.UpdateViews.Update;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A custom genus whose only species is merged into an official one by a match (custom species in their families,
 * contract §3): it goes in the same write, with its emptied folders, and is not said again as kept apart.
 */
class CustomGenusMergeTest {

    @TempDir
    Path dir;

    @Test
    void mergingTheLastSpeciesOfACustomGenusRemovesTheGenusAndItsFolders() throws Exception {
        UpdateFixture f = new UpdateFixture(dir);
        TestBundles.addCustom(f.db, "U2", "genus", "Neptis", "A2", "A1");
        TestBundles.addCustom(f.db, "U1", "species", "Neptis sankara", "U2", "A1");
        Photo photo = f.add("U1");
        assertThat(photo.relPath()).startsWith("images/Nymphalidae/Danainae/Neptis/Neptis_sankara_[U1]/");
        // v2 brings Neptis (with Neptis sankara) into Papilionidae: the custom genus is kept apart, its species offered
        Updates updates = new Updates(() -> f.library, UpdateBundles.bundles(UpdateFixture.v1(),
                UpdateBundles.derive(UpdateFixture.v1(), "2026-02-01").add("A20", "A10", "genus", "Neptis", null)
                        .add("A21", "A20", "species", "Neptis sankara", null).build()), f.clock);
        updates.startup();
        updates.apply();
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();
        assertThat(updates.update().result().genusClash()).extracting(c -> c.genus().id()).containsExactly("U2");

        updates.merge("U1", "A21");
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();
        Update merged = updates.update();

        assertThat(merged.state()).isEqualTo("done");
        assertThat(f.rows("SELECT COUNT(*) FROM taxon WHERE id IN ('U1', 'U2')")).containsExactly("0");
        assertThat(f.rows("SELECT COUNT(*) FROM change_log WHERE kind = 'custom.genus.removed'"
                + " AND json_extract(payload_json, '$.id') = 'U2'")).containsExactly("1");
        assertThat(f.file("images/Nymphalidae")).as("the genus' folder and those above it, emptied").doesNotExist();
        assertThat(f.rows("SELECT rel_path FROM image WHERE id = " + photo.id())).singleElement().asString()
                .startsWith("images/Papilionidae/Papilioninae/Neptis/Neptis_sankara_[A21]/");
        assertThat(merged.result().genusClash()).isEmpty();
        assertThat(updates.update().last().genusClash()).as("not said again").isEmpty();
    }
}
