package com.butterflyatlas.app.updates;

import com.butterflyatlas.app.testing.TestBundles;
import com.butterflyatlas.app.testing.UpdateBundles;
import com.butterflyatlas.app.updates.UpdateViews.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A bundle update over placed custom species (custom species in their families, contract §3, §7): a custom genus folded
 * into the official genus of its name and family with its species' files, one kept apart in another family, a genus no
 * longer in the list still holding custom species, and a custom subspecies whose species was renamed, all in the result.
 */
class UpdatesCustomGeneraTest {

    @TempDir
    Path dir;

    private UpdateFixture f;

    /**
     * Placed custom species: Neptis sankara (U1) in the custom genus Neptis (U2, Danainae), with a photo; Tirumala
     * gautama (U3) in Tirumala, with a photo; Danaus chrysippus alcippus (U4) in Danaus; Graphium doson (U6) in the custom
     * genus Graphium (U5, Danainae).
     */
    @BeforeEach
    void setUp() {
        f = new UpdateFixture(dir);
        TestBundles.addCustom(f.db, "U2", "genus", "Neptis", "A2", "A1");
        TestBundles.addCustom(f.db, "U1", "species", "Neptis sankara", "U2", "A1");
        TestBundles.addCustom(f.db, "U3", "species", "Tirumala gautama", "A7", "A1");
        TestBundles.addCustom(f.db, "U4", "species", "Danaus chrysippus alcippus", "A4", "A1");
        TestBundles.addCustom(f.db, "U5", "genus", "Graphium", "A2", "A1");
        TestBundles.addCustom(f.db, "U6", "species", "Graphium doson", "U5", "A1");
        f.add("U1");
        f.add("U3");
    }

    @Test
    void theStepFoldsInKeepsApartAndTheResultSaysSo() throws Exception {
        Updates updates = new Updates(() -> f.library, UpdateBundles.bundles(UpdateFixture.v1(),
                UpdateBundles.derive(UpdateFixture.v1(), "2026-02-01").add("A20", "A3", "genus", "Neptis", "Sailers")
                        .add("A21", "A10", "genus", "Graphium", null).remove("A8").remove("A7")
                        .rename("A5", "Danaus bataviana").build()), f.clock);
        updates.startup();
        String before = f.rows("SELECT file_name FROM image WHERE taxon_id = 'U1'").getFirst();

        updates.apply();
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();
        Result result = updates.update().result();

        assertThat(f.rows("SELECT id, parent_id, family_id, ancestor_path FROM taxon WHERE id IN ('U1', 'U2', 'U6') ORDER BY id"))
                .containsExactly("U1|A20|A1|/G:butterflies/A1/A2/A3/A20/U1/", "U6|U5|A1|/G:butterflies/A1/A2/U5/U6/");
        assertThat(f.rows("SELECT rel_path FROM image WHERE taxon_id = 'U1'")).containsExactly(
                "images/Nymphalidae/Danainae/Danaini/Neptis/Neptis_sankara_[U1]/" + before);
        assertThat(f.file("images/Nymphalidae/Danainae/Danaini/Neptis/Neptis_sankara_[U1]/" + before)).isRegularFile();
        assertThat(f.file("images/Nymphalidae/Danainae/Neptis")).as("the folded genus' folder").doesNotExist();

        assertThat(result.foldedIn()).hasSize(1);
        assertThat(result.foldedIn().getFirst().genus()).isEqualTo(new UpdateViews.Ref("U2", "Neptis", null));
        assertThat(result.foldedIn().getFirst().into()).isEqualTo(new UpdateViews.Ref("A20", "Neptis", "Sailers"));
        assertThat(result.foldedIn().getFirst().species()).extracting(UpdateViews.Ref::id).containsExactly("U1");
        assertThat(result.genusClash()).hasSize(1);
        assertThat(result.genusClash().getFirst().genus().id()).isEqualTo("U5");
        assertThat(result.genusClash().getFirst().official().id()).isEqualTo("A21");
        assertThat(result.genusClash().getFirst().family()).isEqualTo("Papilionidae");
        assertThat(result.genusGone()).hasSize(1);
        assertThat(result.genusGone().getFirst().genus().id()).isEqualTo("A7");
        assertThat(result.genusGone().getFirst().species()).extracting(UpdateViews.Ref::id).containsExactly("U3");
        assertThat(result.subspeciesToRename()).containsExactly(new UpdateViews.SubspeciesToRename(
                new UpdateViews.Ref("U4", "Danaus chrysippus alcippus", null),
                new UpdateViews.Ref("A5", "Danaus bataviana", "Plain Tiger"), "Danaus bataviana alcippus"));
        assertThat(result.placed()).as("a bundle update places nothing").isNull();
        assertThat(f.rows("SELECT COUNT(*) FROM change_log WHERE kind = 'custom.genus.removed'"
                + " AND json_extract(payload_json, '$.id') = 'U2'")).containsExactly("1");
        assertThat(List.of(f.rows("SELECT active FROM taxon WHERE id = 'A7'").getFirst())).containsExactly("0");
    }
}
