package com.butterflyatlas.app.updates;

import com.butterflyatlas.app.AtlasException;
import com.butterflyatlas.app.taxa.TaxonViews.Crumb;
import com.butterflyatlas.app.testing.TestBundles;
import com.butterflyatlas.app.testing.UpdateBundles;
import com.butterflyatlas.app.updates.UpdateViews.NewGenus;
import com.butterflyatlas.app.updates.UpdateViews.PlacementView;
import com.butterflyatlas.app.updates.UpdateViews.Ref;
import com.butterflyatlas.app.updates.UpdateViews.Update;
import com.butterflyatlas.app.updates.Updates.GenusPlace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The one-time placement of custom species in their genera (custom species in their families, contract §6) as a
 * {@code place} update: what is pending, Apply with the new genera's places, the photos moving with file names kept,
 * Custom additions' folder removed when empty, the pause on a taken target, and the result.
 */
class UpdatesPlacementTest {

    private static final String ADDITIONS = "images/Custom_additions/";

    @TempDir
    Path dir;

    private UpdateFixture f;
    private Updates updates;

    /**
     * An unplaced library: Neptis sankara (U1, Nymphalidae, 1 photo), Danaus sankara (U2, Nymphalidae, 2 photos: Danaus
     * finds it) and Neptis soma (U3, no photo), all under Custom additions.
     */
    @BeforeEach
    void setUp() {
        f = new UpdateFixture(dir);
        TestBundles.addLegacyCustom(f.db, "U1", "Neptis sankara", "Broad-banded Sailer", "A1");
        TestBundles.addLegacyCustom(f.db, "U2", "Danaus sankara", null, "A1");
        TestBundles.addLegacyCustom(f.db, "U3", "Neptis soma", null, "A9");
        f.add("U1");
        f.add("U2", 2);
        updates = new Updates(() -> f.library, UpdateBundles.bundles(UpdateFixture.v1()), f.clock);
        updates.startup();
    }

    private Update placed(List<GenusPlace> genera) throws InterruptedException {
        updates.place(genera);
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();
        return updates.update();
    }

    @Test
    void whatIsPendingNamesTheSpeciesPhotosAndNewGeneraWithTheFamilyOfTheirFirstSpecies() {
        PlacementView view = updates.placement();

        assertThat(view.state()).isEqualTo("pending");
        assertThat(view.species()).isEqualTo(3);
        assertThat(view.photos()).isEqualTo(3);
        assertThat(view.newGenera()).containsExactly(new NewGenus("Neptis", new Ref("A1", "Nymphalidae",
                "Brush-footed Butterflies"), List.of(new Ref("U1", "Neptis sankara", "Broad-banded Sailer"),
                new Ref("U3", "Neptis soma", null))));
        assertThat(updates.placementStatus()).isEqualTo(new UpdateViews.PlacementStatus(true, false, 3));

        updates.placeLater();
        assertThat(updates.placement().later()).isTrue();
        assertThat(updates.placementStatus().later()).isTrue();
    }

    @Test
    void aNewGenusWithoutAPlaceIsRefusedAndNothingIsWritten() {
        assertThatThrownBy(() -> updates.place(List.of())).isInstanceOfSatisfying(AtlasException.class, e -> {
            assertThat(e.code()).isEqualTo("place_needed");
            assertThat(e.getMessage()).isEqualTo("Choose the family for the new genus Neptis.");
        });
        assertThatThrownBy(() -> updates.place(List.of(new GenusPlace("Neptis", "A1", "A10", null))))
                .isInstanceOfSatisfying(AtlasException.class, e -> assertThat(e.code()).isEqualTo("bad_place"));
        assertThat(f.rows("SELECT COUNT(*) FROM taxonomy_update")).containsExactly("0");
        assertThat(f.rows("SELECT COUNT(*) FROM taxon WHERE rank = 'genus' AND source = 'manual'")).containsExactly("0");
        assertThat(f.library.gate().isClosed()).as("opened again").isFalse();
    }

    @Test
    void applyMakesTheNewGeneraAndMovesEverySpeciesWithItsPhotosIntoItsGenus() throws Exception {
        Files.createDirectories(f.file(ADDITIONS + "Neptis_soma_[U3]")); // an empty folder of a species with no photo
        List<String> before = f.rows("SELECT file_name FROM image WHERE taxon_id LIKE 'U%' ORDER BY id");

        Update done = placed(List.of(new GenusPlace("Neptis", "A1", "A2", null), new GenusPlace("Other", "A9", null, null)));

        assertThat(done.state()).isEqualTo("done");
        assertThat(done.kind()).isEqualTo("place");
        assertThat(f.rows("SELECT id, parent_id, family_id, ancestor_path FROM taxon WHERE id GLOB 'U[0-9]*' ORDER BY id"))
                .containsExactly("U1|U4|A1|/G:butterflies/A1/A2/U4/U1/", "U2|A4|A1|/G:butterflies/A1/A2/A3/A4/U2/",
                        "U3|U4|A1|/G:butterflies/A1/A2/U4/U3/", "U4|A2|A1|/G:butterflies/A1/A2/U4/");
        assertThat(f.rows("SELECT file_name FROM image WHERE taxon_id LIKE 'U%' ORDER BY id")).as("names kept")
                .isEqualTo(before);
        for (String row : f.rows("SELECT rel_path FROM image WHERE taxon_id LIKE 'U%'")) {
            assertThat(f.file(row)).isRegularFile();
        }
        assertThat(f.rows("SELECT rel_path FROM image WHERE taxon_id = 'U1'")).containsExactly(
                "images/Nymphalidae/Danainae/Neptis/Neptis_sankara_[U1]/Neptis_sankara_01.jpg");
        assertThat(f.file(ADDITIONS)).as("emptied: removed").doesNotExist();
        assertThat(f.rows("SELECT COUNT(*) FROM change_log WHERE kind = 'photo.move'")).containsExactly("3");
        assertThat(done.result().placed().species()).isEqualTo(3);
        assertThat(done.result().placed().newGenera()).containsExactly(new UpdateViews.NewGenusPlaced(
                new Ref("U4", "Neptis", null), List.of(new Crumb("A1", "family", "Nymphalidae", "Brush-footed Butterflies"),
                new Crumb("A2", "subfamily", "Danainae", "Milkweed Butterflies"))));
        assertThat(done.result().moved()).isEqualTo(3);
        assertThat(done.result().keptFolders()).isEmpty();
        assertThat(done.result().genusGone()).isEmpty();
        assertThat(updates.placement().state()).isEqualTo("done");
        assertThat(f.library.gate().isClosed()).isFalse();

        updates = new Updates(() -> f.library, UpdateBundles.bundles(UpdateFixture.v1()), f.clock);
        updates.startup();
        assertThat(updates.placement().state()).as("after a restart").isEqualTo("none");
        assertThat(updates.update().last().placed().species()).as("the result is kept").isEqualTo(3);
        assertThatThrownBy(() -> updates.place(List.of())).isInstanceOfSatisfying(AtlasException.class,
                e -> assertThat(e.code()).isEqualTo("nothing_to_place"));
    }

    @Test
    void aStrayFileKeepsCustomAdditionsFolderAndIsListed() throws Exception {
        Files.writeString(f.file(ADDITIONS + "notes.txt"), "mine");

        Update done = placed(List.of(new GenusPlace("Neptis", "A1", "A2", "A3")));

        assertThat(done.result().keptFolders()).containsExactly(ADDITIONS);
        assertThat(f.file(ADDITIONS + "notes.txt")).exists();
        assertThat(f.file(ADDITIONS + "Neptis_sankara_[U1]")).doesNotExist();
        assertThat(f.rows("SELECT parent_id FROM taxon WHERE id = 'U4'")).containsExactly("A3");
    }

    @Test
    void aTakenTargetPausesItAndRetryFinishesOnceItIsFreed() throws Exception {
        String name = f.rows("SELECT file_name FROM image WHERE taxon_id = 'U1'").getFirst();
        Path taken = f.file("images/Nymphalidae/Danainae/Neptis/Neptis_sankara_[U1]/" + name);
        Files.createDirectories(taken.getParent());
        Files.writeString(taken, "someone else's");

        updates.place(List.of(new GenusPlace("Neptis", "A1", "A2", null)));
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();

        assertThat(updates.update().state()).isEqualTo("paused");
        assertThat(updates.update().notice().code()).isEqualTo("target_exists");
        assertThat(updates.placement().state()).isEqualTo("paused");
        assertThatThrownBy(() -> updates.place(List.of())).isInstanceOfSatisfying(AtlasException.class, e -> {
            assertThat(e.code()).isEqualTo("busy");
            assertThat(e.getMessage()).isEqualTo("Finish the taxonomy update first.");
        });

        Files.delete(taken);
        updates.retry();
        assertThat(updates.awaitIdle(Duration.ofSeconds(30))).isTrue();
        assertThat(updates.update().state()).isEqualTo("done");
        assertThat(f.rows("SELECT parent_id FROM taxon WHERE id = 'U1'")).containsExactly("U4");
        assertThat(f.rows("SELECT COUNT(*) FROM taxon WHERE id GLOB 'U[0-9]*' AND rank = 'genus'")).as("made once")
                .containsExactly("1");
    }
}
