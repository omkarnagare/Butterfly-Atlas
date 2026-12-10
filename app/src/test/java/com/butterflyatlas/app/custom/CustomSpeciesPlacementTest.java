package com.butterflyatlas.app.custom;

import com.butterflyatlas.app.AtlasException;
import com.butterflyatlas.app.imaging.ImageIoPhotoProcessor;
import com.butterflyatlas.app.library.Library;
import com.butterflyatlas.app.photos.Photo;
import com.butterflyatlas.app.photos.PhotoStore;
import com.butterflyatlas.app.taxa.Placement;
import com.butterflyatlas.app.taxa.TaxonService;
import com.butterflyatlas.app.taxa.TaxonViews.Count;
import com.butterflyatlas.app.taxa.TaxonViews.Crumb;
import com.butterflyatlas.app.taxa.TaxonViews.TaxonDetail;
import com.butterflyatlas.app.testing.TestBundles;
import com.butterflyatlas.app.testing.TestClock;
import com.butterflyatlas.app.testing.TestImages;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static com.butterflyatlas.app.custom.CustomSpeciesTest.rows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Custom species in their genus (custom species in their families, contract §3, §4): placed by the first word of the
 * name, a new custom genus made where the user says, moved by a rename, the custom genus removed with its last species;
 * the old way (Custom additions) while the library is unplaced.
 */
class CustomSpeciesPlacementTest {

    @TempDir
    Path dir;

    private final TestClock clock = new TestClock();
    private Library library;
    private TaxonService taxa;
    private PhotoStore photos;
    private CustomSpecies custom;
    private int seed;

    @BeforeEach
    void setUp() {
        library = TestBundles.fixtureLibrary(dir);
        taxa = new TaxonService(() -> library.database());
        photos = new PhotoStore(() -> library, new ImageIoPhotoProcessor(), clock, id -> { });
        custom = new CustomSpecies(() -> library, taxa, clock);
    }

    private Photo add(String taxonId) {
        clock.advance(Duration.ofMinutes(1));
        return photos.add(taxonId, new ByteArrayInputStream(TestImages.jpeg(40, 30, ++seed)), "image/jpeg", null, List.of())
                .photo();
    }

    private Path file(String relPath) {
        return library.folder().resolve(relPath);
    }

    private List<String> rows(String sql) {
        return CustomSpeciesTest.rows(library.database(), sql);
    }

    private static AtlasException refused(Runnable r) {
        try {
            r.run();
        } catch (AtlasException e) {
            return e;
        }
        throw new AssertionError("not refused");
    }

    @Test
    void aKnownGenusTakesTheSpeciesWhateverFamilyWasGiven() {
        TaxonDetail added = custom.add("A1", "papilio agenor", "Great Mormon");

        assertThat(added.id()).isEqualTo("U1");
        assertThat(added.family()).isEqualTo("Papilionidae");
        assertThat(added.familyId()).isEqualTo("A9");
        assertThat(added.path()).extracting(Crumb::id).containsExactly("G:butterflies", "A9", "A10", "A11");
        assertThat(added.folder()).isEqualTo("images/Papilionidae/Papilioninae/Papilio/Papilio_agenor_[U1]/");
        assertThat(rows("SELECT parent_id, ancestor_path, family_id FROM taxon WHERE id = 'U1'"))
                .containsExactly("A11|/G:butterflies/A9/A10/A11/U1/|A9");
        assertThat(taxa.taxon("A9").species()).isEqualTo(new Count(0, 4));
        assertThat(rows("SELECT payload_json FROM change_log WHERE kind = 'taxon.add'")).containsExactly("{\"id\":\"U1\","
                + "\"name\":\"Papilio agenor\",\"common\":\"Great Mormon\",\"familyId\":\"A9\"}");
        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE rank = 'genus' AND source = 'manual'")).containsExactly("0");
    }

    @Test
    void aNewGenusIsMadeInTheTribeChosenWithItsFirstSpecies() {
        TaxonDetail added = custom.add(new CustomSpecies.Place("A1", "A2", "A3"), "Athymodes nana", null);

        assertThat(added.id()).isEqualTo("U1");
        assertThat(added.path()).extracting(Crumb::id).containsExactly("G:butterflies", "A1", "A2", "A3", "U2");
        assertThat(added.folder()).isEqualTo("images/Nymphalidae/Danainae/Danaini/Athymodes/Athymodes_nana_[U1]/");
        assertThat(rows("SELECT id, parent_id, rank, name, source, group_key, family_id, ancestor_path, folder_name, active,"
                + " sort_key FROM taxon WHERE id = 'U2'")).containsExactly(
                "U2|A3|genus|Athymodes|manual|butterflies|A1|/G:butterflies/A1/A2/A3/U2/|Athymodes|1|athymodes");
        assertThat(rows("SELECT kind, text FROM taxon_fts WHERE taxon_id = 'U2'")).containsExactly("name|Athymodes");
        assertThat(rows("SELECT kind, payload_json FROM change_log WHERE kind = 'custom.genus.added'")).containsExactly(
                "custom.genus.added|{\"id\":\"U2\",\"name\":\"Athymodes\",\"parentId\":\"A3\",\"familyId\":\"A1\"}");
        TaxonDetail genus = taxa.taxon("U2");
        assertThat(genus.source()).isEqualTo("manual");
        assertThat(genus.family()).isEqualTo("Nymphalidae");
        assertThat(taxa.children("A3")).extracting(c -> c.id()).containsExactly("U2", "A4", "A7");

        TaxonDetail second = custom.add(CustomSpecies.Place.NONE, "Athymodes bella", null);
        assertThat(second.id()).as("the genus is known now; numbers are shared").isEqualTo("U3");
        assertThat(second.path()).extracting(Crumb::id).endsWith("U2");
        assertThat(taxa.taxon("U2").species()).isEqualTo(new Count(0, 2));
    }

    @Test
    void notSureOfTheTribePutsTheGenusUnderTheSubfamily() {
        TaxonDetail added = custom.add(new CustomSpecies.Place("A1", "A2", null), "Athymodes nana", null);

        assertThat(added.path()).extracting(Crumb::id).containsExactly("G:butterflies", "A1", "A2", "U2");
        assertThat(added.folder()).isEqualTo("images/Nymphalidae/Danainae/Athymodes/Athymodes_nana_[U1]/");
    }

    @Test
    void aFamilyWithNoSubfamiliesTakesTheGenusItself() {
        TestBundles.retire(library.database(), "A10");

        TaxonDetail added = custom.add(CustomSpecies.Place.family("A9"), "Graphium sarpedon", null);

        assertThat(added.path()).extracting(Crumb::id).containsExactly("G:butterflies", "A9", "U2");
        AtlasException e = refused(() -> custom.add(new CustomSpecies.Place("A9", "A10", null), "Iphiclides podalirius", null));
        assertThat(e.code()).isEqualTo("bad_place");
        assertThat(e.getMessage()).isEqualTo("Papilionidae has no subfamilies.");
    }

    @Test
    void aNewGenusNeedsItsFamilyAndSubfamilyAndAFittingTribe() {
        AtlasException noFamily = refused(() -> custom.add(CustomSpecies.Place.NONE, "Athymodes nana", null));
        assertThat(noFamily.code()).isEqualTo("place_needed");
        assertThat(noFamily.getMessage()).isEqualTo("Choose the family for the new genus Athymodes.");
        AtlasException noSubfamily = refused(() -> custom.add("A1", "Athymodes nana", null));
        assertThat(noSubfamily.code()).isEqualTo("place_needed");
        assertThat(noSubfamily.getMessage()).isEqualTo("Choose the subfamily for the new genus Athymodes.");
        AtlasException otherSubfamily = refused(() -> custom.add(new CustomSpecies.Place("A1", "A10", null), "Athymodes nana", null));
        assertThat(otherSubfamily.code()).isEqualTo("bad_place");
        assertThat(otherSubfamily.getMessage()).isEqualTo("That subfamily is not in Nymphalidae.");
        AtlasException otherTribe = refused(() -> custom.add(new CustomSpecies.Place("A9", "A10", "A3"), "Graphium nana", null));
        assertThat(otherTribe.code()).isEqualTo("bad_place");
        assertThat(otherTribe.getMessage()).isEqualTo("That tribe is not in Papilioninae.");
        AtlasException notAFamily = refused(() -> custom.add(new CustomSpecies.Place("A2", "A3", null), "Athymodes nana", null));
        assertThat(notAFamily.code()).isEqualTo("invalid");
        assertThat(notAFamily.getMessage()).isEqualTo("Choose the species' family.");

        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE source = 'manual'")).as("nothing written").containsExactly("0");
        assertThat(custom.add(new CustomSpecies.Place("A1", "A2", null), "Athymodes nana", null).id())
                .as("no number was used up").isEqualTo("U1");
    }

    @Test
    void theCheckSaysWhereTheNameWouldGo() {
        custom.add(new CustomSpecies.Place("A1", "A2", "A3"), "Athymodes nana", null);

        assertThat(custom.check("papilio agenor", null).placement()).isEqualTo(new Placement.View("Papilio", false, List.of(
                new Crumb("A9", "family", "Papilionidae", "Swallowtails"), new Crumb("A10", "subfamily", "Papilioninae", null),
                new Crumb("A11", "genus", "Papilio", "Swallowtails")), null));
        assertThat(custom.check("Athymodes bella", null).placement().path()).extracting(Crumb::id)
                .containsExactly("A1", "A2", "A3", "U2");
        assertThat(custom.check("Neptis sankara", null).placement()).isEqualTo(new Placement.View("Neptis", true, List.of(), null));
        assertThat(custom.check("Neptis", null).placement()).as("not a name").isNull();
    }

    @Test
    void whileUnplacedNewSpeciesGoTheOldWay() {
        TestBundles.addManualSpecies(library.database(), "U1", "Neptis sankara", "A1");

        assertThat(custom.check("Papilio agenor", null).placement()).isEqualTo(new Placement.View("Papilio", false, List.of(), true));
        assertThat(custom.check("Athymodes nana", null).placement()).isEqualTo(new Placement.View("Athymodes", true, List.of(), true));
        TaxonDetail known = custom.add(CustomSpecies.Place.NONE, "Papilio agenor", null);
        assertThat(known.path()).extracting(Crumb::id).containsExactly("G:butterflies", "U:butterflies");
        assertThat(known.familyId()).as("from its genus").isEqualTo("A9");
        assertThat(known.folder()).isEqualTo("images/Custom_additions/Papilio_agenor_[U2]/");
        AtlasException noFamily = refused(() -> custom.add(CustomSpecies.Place.NONE, "Athymodes nana", null));
        assertThat(noFamily.code()).isEqualTo("place_needed");
        assertThat(noFamily.getMessage()).isEqualTo("Choose the family.");
        TaxonDetail fresh = custom.add(CustomSpecies.Place.family("A1"), "Athymodes nana", null);
        assertThat(fresh.path()).extracting(Crumb::id).containsExactly("G:butterflies", "U:butterflies");
        assertThat(fresh.familyId()).isEqualTo("A1");
        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE rank = 'genus' AND source = 'manual'")).containsExactly("0");
    }

    @Test
    void aRenameToAnotherGenusMovesTheSpeciesAndItsPhotosAcrossFamilies() throws Exception {
        custom.add(CustomSpecies.Place.NONE, "Papilio agenor", "Great Mormon");
        Photo photo = add("U1");
        byte[] bytes = Files.readAllBytes(file(photo.relPath()));
        String old = "images/Papilionidae/Papilioninae/Papilio/Papilio_agenor_[U1]/";
        assertThat(photo.relPath()).isEqualTo(old + "Papilio_agenor_01.jpg");

        TaxonDetail renamed = custom.rename("U1", "Danaus agenor", "Great Mormon");

        String now = "images/Nymphalidae/Danainae/Danaini/Danaus/Danaus_agenor_[U1]/";
        assertThat(renamed.folder()).isEqualTo(now);
        assertThat(renamed.familyId()).isEqualTo("A1");
        assertThat(rows("SELECT parent_id, ancestor_path, family_id FROM taxon WHERE id = 'U1'"))
                .containsExactly("A4|/G:butterflies/A1/A2/A3/A4/U1/|A1");
        assertThat(rows("SELECT rel_path FROM image WHERE id = " + photo.id())).containsExactly(now + "Danaus_agenor_01.jpg");
        assertThat(Files.readAllBytes(file(now + "Danaus_agenor_01.jpg"))).isEqualTo(bytes);
        assertThat(file(old)).doesNotExist();
        assertThat(file("images/Papilionidae")).as("the folders above it, emptied, go with it").doesNotExist();
        assertThat(file("images")).exists();
        assertThat(taxa.taxon("A9").species()).isEqualTo(new Count(0, 3));
        assertThat(taxa.taxon("A4").species()).isEqualTo(new Count(1, 3));
    }

    @Test
    void aRenameIntoANewGenusAsksWhereAndLeavingACustomGenusRemovesIt() throws Exception {
        custom.add(CustomSpecies.Place.NONE, "Papilio agenor", null);
        Photo photo = add("U1");

        AtlasException needed = refused(() -> custom.rename("U1", "Athymodes agenor", null));
        assertThat(needed.code()).isEqualTo("place_needed");
        assertThat(needed.getMessage()).isEqualTo("Choose the family for the new genus Athymodes.");
        assertThat(file(photo.relPath())).as("nothing moved").exists();

        TaxonDetail moved = custom.rename("U1", "Athymodes agenor", null, new CustomSpecies.Place("A1", "A2", null));
        String genusFolder = "images/Nymphalidae/Danainae/Athymodes/";
        assertThat(moved.path()).extracting(Crumb::id).containsExactly("G:butterflies", "A1", "A2", "U2");
        assertThat(file(genusFolder + "Athymodes_agenor_[U1]/Athymodes_agenor_01.jpg")).exists();

        TaxonDetail back = custom.rename("U1", "Papilio agenor", null);
        assertThat(back.path()).extracting(Crumb::id).endsWith("A11");
        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE id = 'U2'")).as("left empty: removed").containsExactly("0");
        assertThat(rows("SELECT COUNT(*) FROM taxon_fts WHERE taxon_id = 'U2'")).containsExactly("0");
        assertThat(rows("SELECT payload_json FROM change_log WHERE kind = 'custom.genus.removed'"))
                .containsExactly("{\"id\":\"U2\",\"name\":\"Athymodes\"}");
        assertThat(file(genusFolder)).doesNotExist();
        assertThat(custom.add(new CustomSpecies.Place("A1", "A2", null), "Athymodes nana", null).path())
                .as("U2 is never given again").extracting(Crumb::id).containsExactly("G:butterflies", "A1", "A2", "U4");
        assertThat(rows("SELECT id FROM taxon WHERE source = 'manual' ORDER BY id")).containsExactly("U1", "U3", "U4");
    }

    @Test
    void aRenameKeepingTheGenusWordStaysInAGenusNoLongerInTheList() {
        custom.add(CustomSpecies.Place.NONE, "Tirumala septentrionis", null);
        TestBundles.retire(library.database(), "A7");
        TestBundles.retire(library.database(), "A8");

        assertThat(custom.check("Tirumala gautama", "U1").placement().path()).extracting(Crumb::id).endsWith("A7");
        assertThat(custom.check("Tirumala gautama", null).placement().newGenus()).as("for a new species, a new genus").isTrue();
        TaxonDetail renamed = custom.rename("U1", "Tirumala gautama", null);

        assertThat(renamed.path()).extracting(Crumb::id).endsWith("A7");
        assertThat(taxa.taxon("A7").active()).isFalse();
    }

    @Test
    void deletingTheLastSpeciesOfACustomGenusRemovesItAndItsFolder() throws Exception {
        custom.add(new CustomSpecies.Place("A1", "A2", null), "Athymodes nana", null);
        custom.add(CustomSpecies.Place.NONE, "Athymodes bella", null);
        Files.createDirectories(file("images/Nymphalidae/Danainae/Athymodes/Athymodes_nana_[U1]"));
        Files.createDirectories(file("images/Nymphalidae/Danainae/Athymodes/Athymodes_bella_[U3]"));

        custom.delete("U1");
        assertThat(rows("SELECT id FROM taxon WHERE source = 'manual' ORDER BY id")).containsExactly("U2", "U3");
        assertThat(file("images/Nymphalidae/Danainae/Athymodes")).exists();

        custom.delete("U3");
        assertThat(rows("SELECT id FROM taxon WHERE source = 'manual'")).isEmpty();
        assertThat(file("images/Nymphalidae")).as("the folders above it, emptied, go with it").doesNotExist();
        assertThat(file("images")).exists();
        assertThat(rows("SELECT kind FROM change_log WHERE kind LIKE 'custom.genus.%' ORDER BY id"))
                .containsExactly("custom.genus.added", "custom.genus.removed");
    }

    @Test
    void aRenameAwayRemovesTheEmptiedFoldersAboveUpToOneHoldingAnotherFile() throws Exception {
        custom.add(CustomSpecies.Place.NONE, "Tirumala sankara", null);
        Photo photo = add("U1");
        String genus = "images/Nymphalidae/Danainae/Danaini/Tirumala/";
        assertThat(photo.relPath()).startsWith(genus + "Tirumala_sankara_[U1]/");
        Files.writeString(file(genus + ".DS_Store"), "finder"); // clutter: does not keep a folder
        Files.writeString(file("images/Nymphalidae/Danainae/notes.txt"), "mine");

        custom.rename("U1", "Papilio sankara", null);

        assertThat(file(genus)).as("emptied but for clutter").doesNotExist();
        assertThat(file("images/Nymphalidae/Danainae/Danaini")).doesNotExist();
        assertThat(file("images/Nymphalidae/Danainae/notes.txt")).as("a folder with another file stays").exists();
        assertThat(file("images/Papilionidae/Papilioninae/Papilio/Papilio_sankara_[U1]/Papilio_sankara_01.jpg")).exists();
    }

    @Test
    void aStrayFileKeepsTheCustomGenusFolderButNotItsRow() throws Exception {
        custom.add(new CustomSpecies.Place("A1", "A2", null), "Athymodes nana", null);
        Files.createDirectories(file("images/Nymphalidae/Danainae/Athymodes"));
        Files.writeString(file("images/Nymphalidae/Danainae/Athymodes/notes.txt"), "mine");

        custom.delete("U1");

        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE id = 'U2'")).containsExactly("0");
        assertThat(file("images/Nymphalidae/Danainae/Athymodes/notes.txt")).exists();
    }

    @Test
    void aRenameThatFailsAfterMakingNewFoldersLeavesNoneOfThem() throws Exception {
        custom.add(CustomSpecies.Place.NONE, "Papilio agenor", null);
        Photo first = add("U1");
        Photo second = add("U1");
        Files.delete(file(second.relPath())); // the second move fails once the first has made the new folders

        assertThatThrownBy(() -> custom.rename("U1", "Athymodes agenor", null, new CustomSpecies.Place("A1", "A2", "A3")))
                .isInstanceOfSatisfying(AtlasException.class, e -> assertThat(e.kind()).isEqualTo(AtlasException.Kind.NOT_FOUND));

        assertThat(file(first.relPath())).as("put back").exists();
        assertThat(file("images/Nymphalidae")).as("every folder the rename made is gone, deepest first").doesNotExist();
        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE source = 'manual'")).containsExactly("1");
    }

    @Test
    void aRenameNotTakenBackLeavesNoNewFoldersBehind() throws Exception {
        custom.add(CustomSpecies.Place.NONE, "Papilio agenor", null);
        Photo photo = add("U1");
        // A file already where the photo would go: the rename is refused and nothing stays made.
        Path taken = file("images/Nymphalidae/Danainae/Athymodes/Athymodes_agenor_[U1]/Athymodes_agenor_01.jpg");
        Files.createDirectories(taken.getParent());
        Files.writeString(taken, "not a photo");

        assertThatThrownBy(() -> custom.rename("U1", "Athymodes agenor", null, new CustomSpecies.Place("A1", "A2", null)))
                .isInstanceOfSatisfying(AtlasException.class, e -> assertThat(e.code()).isEqualTo("file_exists"));

        assertThat(file(photo.relPath())).exists();
        assertThat(rows("SELECT COUNT(*) FROM taxon WHERE source = 'manual'")).containsExactly("1");
        assertThat(taken).exists();
    }
}
