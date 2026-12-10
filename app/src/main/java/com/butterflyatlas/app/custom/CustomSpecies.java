package com.butterflyatlas.app.custom;

import com.butterflyatlas.app.AtlasException;
import com.butterflyatlas.app.db.ChangeLog;
import com.butterflyatlas.app.imports.ImportSpeciesChoices;
import com.butterflyatlas.app.library.Library;
import com.butterflyatlas.app.library.OpenImports;
import com.butterflyatlas.app.photos.FileNames;
import com.butterflyatlas.app.photos.SpeciesFiles;
import com.butterflyatlas.app.photos.TaxonRef;
import com.butterflyatlas.app.taxa.Placement;
import com.butterflyatlas.app.taxa.TaxonService;
import com.butterflyatlas.app.taxa.TaxonSnapshot;
import com.butterflyatlas.app.taxa.TaxonViews.TaxonDetail;
import com.butterflyatlas.app.taxonomy.BundleLoader;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The user's own species (5a contract §2, §3; custom species in their families, contract §3, §4): a confirmed species
 * the bundled list lacks, with its scientific name and optional common name, in its genus (named by the first word; a
 * new genus is made with it, see {@link Placement}) and counted there up to the group. While the library is unplaced
 * (some custom species still under Custom additions) a new one goes there the old way, with its family, until the
 * one-time placement. Ids {@code U1}, {@code U2}, … (shared with custom genera) are never reused.
 */
public final class CustomSpecies {

    static final String ADD = "taxon.add";
    static final String RENAME = "taxon.rename";
    static final String DELETE = "taxon.delete";
    static final String GROUP = "butterflies";

    /**
     * The answer of a name check: {@code ok} with the name as it would be stored and where it would go, or the reason it
     * cannot be used ({@code invalid}, {@code in_list}, {@code name_exists}) with the species that has it (null for
     * {@code invalid}).
     */
    public record Check(boolean ok, String name, String code, String message, TaxonRef taxon, Placement.View placement) {
    }

    /**
     * Where a new genus goes, as the user chose it (ignored for a known genus): the family, its subfamily when it has
     * any, and a tribe of that subfamily or none ("Not sure").
     */
    public record Place(String familyId, String subfamilyId, String tribeId) {

        public static final Place NONE = new Place(null, null, null);

        /** The family only (the old way, or a family with no subfamilies). */
        public static Place family(String familyId) {
            return new Place(familyId, null, null);
        }
    }

    private final Supplier<Library> library;
    private final TaxonService taxa;
    private final Clock clock;
    private final List<Runnable> changed = new CopyOnWriteArrayList<>();

    public CustomSpecies(Supplier<Library> library, TaxonService taxa, Clock clock) {
        this.library = library;
        this.taxa = taxa;
        this.clock = clock;
    }

    /**
     * Whether {@code rawName} can be the name of a new custom species, or of {@code id} (renamed; null for none), and
     * where it would go.
     */
    public Check check(String rawName, String id) {
        String name;
        try {
            name = CustomNames.name(rawName);
        } catch (AtlasException e) {
            return new Check(false, null, e.code(), e.getMessage(), null, null);
        }
        try {
            Placement.View placement = library.get().database().read(c -> {
                CustomNames.requireFree(c, name, id);
                return Placement.view(c, name, id);
            });
            return new Check(true, name, null, null, null, placement);
        } catch (NameBlocked e) {
            return new Check(false, null, e.code(), e.getMessage(), e.taxon(), null);
        }
    }

    /** As {@link #add(Place, String, String)} with the family only (a known genus, or the old way). */
    public TaxonDetail add(String familyId, String rawName, String rawCommon) {
        return add(Place.family(familyId), rawName, rawCommon);
    }

    /**
     * Adds a custom species: in its genus, a new genus made where {@code place} says (400 {@code place_needed} or
     * {@code bad_place}, see {@link Placement#parentForNew}); while the library is unplaced, under Custom additions with
     * its genus' family, or {@code place}'s for a new genus (400 {@code place_needed} without one). Adding, renaming and
     * deleting are refused while a taxonomy update runs, waits or is paused.
     */
    public TaxonDetail add(Place place, String rawName, String rawCommon) {
        return changed(library.get().gate().whileOpen(() -> added(rawName, rawCommon, place)));
    }

    /** Runs {@code listener} after each add, rename and delete (a taxonomy update's match count follows them). */
    public void onChange(Runnable listener) {
        changed.add(listener);
    }

    private <T> T changed(T result) {
        changed.forEach(Runnable::run);
        return result;
    }

    private TaxonDetail added(String rawName, String rawCommon, Place place) {
        String name = CustomNames.name(rawName);
        String common = CustomNames.common(rawCommon);
        Place where = place == null ? Place.NONE : place;
        String id = library.get().database().write(c -> {
            CustomNames.requireFree(c, name, null);
            long last = Placement.lastNumber(c);
            String added = "U" + (last + 1);
            Instant now = clock.instant();
            Spot spot = spot(c, name, null, where, () -> "U" + (last + 2), now);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO taxon (id, parent_id, rank, name, common_name,"
                    + " group_key, source, inat_id, ancestor_path, folder_name, active, sort_key, family_id)"
                    + " VALUES (?, ?, 'species', ?, ?, ?, 'manual', NULL, ?, ?, 1, ?, ?)")) {
                ps.setString(1, added);
                ps.setString(2, spot.parentId());
                ps.setString(3, name);
                ps.setString(4, common);
                ps.setString(5, GROUP);
                ps.setString(6, spot.path() + added + "/");
                ps.setString(7, folderName(name, added));
                ps.setString(8, sortKey(name));
                ps.setString(9, spot.familyId());
                ps.executeUpdate();
            }
            index(c, added, name, common);
            ChangeLog.record(c, now, ADD, ChangeLog.payload("id", added, "name", name, "common", common,
                    "familyId", spot.familyId()));
            return added;
        });
        return taxa.taxon(id);
    }

    /** Where a custom species goes: its parent, the parent's path, its family. */
    private record Spot(String parentId, String path, String familyId) {
    }

    /**
     * Where the species {@code id} (null: a new one) named {@code name} goes. Unplaced library: Custom additions, of its
     * genus' family, else {@code place}'s family (400 {@code place_needed} without one; for a rename its own family is
     * kept). Placed: its own genus when the genus word is that genus' name, else the genus of that name, else a new
     * custom genus numbered {@code newGenusId} where {@code place} says.
     */
    private static Spot spot(Connection c, String name, Row old, Place place, Supplier<String> newGenusId, Instant now)
            throws SQLException {
        String genusName = Placement.genusName(name);
        if (old != null ? Placement.additionsId().equals(old.parentId()) : !Placement.placed(c)) {
            Optional<Placement.Genus> genus = Placement.find(c, genusName);
            String familyId;
            if (genus.isPresent() && genus.get().familyId() != null) {
                familyId = genus.get().familyId();
            } else if (place.familyId() != null && !place.familyId().isBlank()) {
                requireFamily(c, place.familyId());
                familyId = place.familyId();
            } else if (old != null) {
                familyId = old.familyId();
            } else {
                throw Placement.placeNeeded("Choose the family.");
            }
            String additions = Placement.additionsId();
            return new Spot(additions, "/" + BundleLoader.groupId(GROUP) + "/" + additions + "/", familyId);
        }
        Optional<Placement.Genus> genus = Placement.own(c, old == null ? null : old.id(), genusName);
        if (genus.isEmpty()) {
            genus = Placement.find(c, genusName);
        }
        if (genus.isPresent()) {
            return new Spot(genus.get().id(), genus.get().path(), genus.get().familyId());
        }
        Placement.Parent parent = Placement.parentForNew(c, genusName, place.familyId(), place.subfamilyId(), place.tribeId());
        String genusId = newGenusId.get();
        Placement.addGenus(c, genusId, genusName, parent, now);
        return new Spot(genusId, parent.path() + genusId + "/", parent.familyId());
    }

    /**
     * Renames a custom species. A change of the common name only moves nothing; a new scientific name moves its photos
     * to the new folder in the same write, their files renamed (see {@link SpeciesFiles}), and removes the old folder
     * when that leaves it empty.
     */
    public TaxonDetail rename(String id, String rawName, String rawCommon) {
        return rename(id, rawName, rawCommon, Place.NONE);
    }

    /**
     * Renames a custom species, as above; a new genus word moves it, rows and files, to that genus (across families too;
     * a new genus is made where {@code place} says, as on add), and a custom genus it leaves empty is removed.
     */
    public TaxonDetail rename(String id, String rawName, String rawCommon, Place place) {
        Library lib = library.get();
        Place where = place == null ? Place.NONE : place;
        return changed(lib.gate().whileOpen(() -> movesFolder(lib, id, rawName)
                ? lib.photoHold().whileFree(() -> renamed(id, rawName, rawCommon, where))
                : renamed(id, rawName, rawCommon, where)));
    }

    /** Whether a rename gives a new scientific name, so the folder moves (refused while a backup holds the photos). */
    private static boolean movesFolder(Library lib, String id, String rawName) {
        String name = CustomNames.name(rawName);
        return lib.database().read(c -> !custom(c, id).name().equals(name));
    }

    private TaxonDetail renamed(String id, String rawName, String rawCommon, Place place) {
        String name = CustomNames.name(rawName);
        String common = CustomNames.common(rawCommon);
        Library lib = library.get();
        SpeciesFiles files = new SpeciesFiles(lib.folder());
        List<String> made = new ArrayList<>();
        String[] emptied = new String[1];
        boolean moved = lib.database().write(c -> {
            Row old = custom(c, id);
            boolean renamed = !old.name().equals(name);
            if (!renamed && Objects.equals(old.common(), common)) {
                return false;
            }
            if (renamed) {
                CustomNames.requireFree(c, name, id);
            }
            Instant now = clock.instant();
            String oldFolder = folder(c, id);
            Spot spot = renamed ? spot(c, name, old, place, () -> {
                try {
                    return "U" + (Placement.lastNumber(c) + 1);
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            }, now) : new Spot(old.parentId(), null, old.familyId());
            try (PreparedStatement ps = c.prepareStatement("UPDATE taxon SET name = ?, common_name = ?, sort_key = ?,"
                    + " folder_name = ?, parent_id = ?, ancestor_path = coalesce(?, ancestor_path), family_id = ? WHERE id = ?")) {
                ps.setString(1, name);
                ps.setString(2, common);
                ps.setString(3, sortKey(name));
                ps.setString(4, folderName(name, id));
                ps.setString(5, spot.parentId());
                ps.setString(6, spot.path() == null ? null : spot.path() + id + "/");
                ps.setString(7, spot.familyId());
                ps.setString(8, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM taxon_fts WHERE taxon_id = ? AND kind IN ('name', 'common')")) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
            index(c, id, name, common);
            if (renamed) {
                String newFolder = folder(c, id);
                made.addAll(newParents(lib, newFolder));
                files.rename(c, id, oldFolder, newFolder, old.name(), name, now);
            }
            ChangeLog.record(c, now, RENAME, ChangeLog.payload("id", id, "from", old.name(), "to", name,
                    "fromCommon", old.common(), "toCommon", common));
            if (!spot.parentId().equals(old.parentId())) {
                emptied[0] = Placement.removeGenusIfEmpty(c, old.parentId(), now);
            }
            return renamed;
        }, () -> {
            files.undo();
            made.forEach(folder -> SpeciesFiles.removeIfEmpty(lib.folder(), folder)); // deepest first
        });
        if (moved) {
            files.removeOldFolder();
        }
        if (emptied[0] != null) {
            SpeciesFiles.removeEmptyWithParents(lib.folder(), emptied[0]);
        }
        return taxa.taxon(id);
    }

    /**
     * The folders above a species' new folder (up to {@code images/}, not included) that are not there yet, deepest first
     * (the order an undo removes them in).
     */
    private static List<String> newParents(Library lib, String folder) {
        List<String> missing = new ArrayList<>();
        int end = folder.lastIndexOf('/', folder.length() - 2);
        while (end > 0) {
            String parent = folder.substring(0, end + 1);
            if (parent.equals("images/") || Files.exists(lib.folder().resolve(parent))) {
                break;
            }
            missing.add(parent);
            end = folder.lastIndexOf('/', end - 1);
        }
        return missing;
    }

    /**
     * Deletes a custom species that has no photos, live or in Recently deleted (else 409 {@code has_photos}). Import
     * items that named it forget it; its search words go with it; its empty folder is removed. Its id is never given
     * again; past exports keep it with the name stored with them.
     */
    public void delete(String id) {
        Library lib = library.get();
        lib.gate().whileOpen(() -> lib.photoHold().whileFree(() -> deleted(id)));
        changed(null);
    }

    private void deleted(String id) {
        Library lib = library.get();
        List<String> folders;
        // the open imports whose items lose the species: marked while the write runs, their revisions up once it committed
        try (OpenImports.Change change = lib.openImports().change()) {
            folders = deletedRow(lib, id, change);
            change.committed();
        }
        folders.forEach(folder -> SpeciesFiles.removeEmptyWithParents(lib.folder(), folder));
    }

    /** Deletes the row; returns its folder and, when a custom genus went with it, the genus' folder. */
    private List<String> deletedRow(Library lib, String id, OpenImports.Change change) {
        return lib.database().write(c -> {
            Row row = custom(c, id);
            lib.openImports().refuseWhileFiling(ImportSpeciesChoices.choosing(c, id), OpenImports.SPECIES_FILING);
            requireNoPhotos(c, id);
            String gone = folder(c, id);
            Instant now = clock.instant();
            change.add(ImportSpeciesChoices.deleted(c, id, now));
            List<String> words = TaxonService.names(c, id, "user");
            for (String sql : new String[] {"DELETE FROM taxon_synonym WHERE taxon_id = ?", "DELETE FROM taxon_fts WHERE taxon_id = ?",
                    "DELETE FROM taxon WHERE id = ?"}) {
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    ps.setString(1, id);
                    ps.executeUpdate();
                }
            }
            ChangeLog.record(c, now, DELETE, ChangeLog.payload("id", id, "name", row.name(), "common", row.common(),
                    "familyId", row.familyId(), "words", words));
            List<String> folders = new ArrayList<>(List.of(gone));
            String genus = Placement.removeGenusIfEmpty(c, row.parentId(), now);
            if (genus != null) {
                folders.add(genus);
            }
            return folders;
        });
    }

    /** 409 {@code has_photos} while any photo, live or in Recently deleted, is of the species. */
    private static void requireNoPhotos(Connection c, String id) throws SQLException {
        int live = 0;
        int deleted = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT deleted_at IS NULL, COUNT(*) FROM image WHERE taxon_id = ?"
                + " GROUP BY deleted_at IS NULL")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getInt(1) == 1) {
                        live = rs.getInt(2);
                    } else {
                        deleted = rs.getInt(2);
                    }
                }
            }
        }
        if (live == 0 && deleted == 0) {
            return;
        }
        String message;
        if (deleted == 0) {
            message = "Move " + its(live) + " first.";
        } else if (live == 0) {
            message = "Empty or restore " + its(deleted) + " in Recently deleted first.";
        } else {
            message = "Move " + its(live) + " and empty or restore " + String.format(Locale.ENGLISH, "%,d", deleted)
                    + " in Recently deleted first.";
        }
        throw new AtlasException(AtlasException.Kind.CONFLICT, "has_photos", message);
    }

    /** "its photo", "its 4 photos", "its 1,340 photos" (as the UI counts; fixes J11). */
    static String its(int photos) {
        return photos == 1 ? "its photo" : "its " + String.format(Locale.ENGLISH, "%,d", photos) + " photos";
    }

    /** A custom species' row. */
    record Row(String id, String name, String common, String familyId, String parentId) {
    }

    /** The custom species {@code id}, or 404 {@code not_found}. */
    static Row custom(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, name, common_name, family_id, parent_id FROM taxon"
                + " WHERE id = ? AND source = 'manual' AND rank = 'species'")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw AtlasException.notFound("There is no custom species " + id + " in your atlas.");
                }
                return new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5));
            }
        }
    }

    /** The species' folder as it is now, relative to the data folder. */
    private static String folder(Connection c, String id) throws SQLException {
        TaxonSnapshot snapshot = TaxonSnapshot.load(c);
        return snapshot.folder(snapshot.find(id).orElseThrow());
    }

    /** {@code Neptis_sankara_[U3]}. */
    static String folderName(String name, String id) {
        return FileNames.safe(name + " [" + id + "]");
    }

    static String sortKey(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** The search rows of a custom species: its name and, when it has one, its common name. */
    static void index(Connection c, String id, String name, String common) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO taxon_fts (taxon_id, kind, text) VALUES (?, ?, ?)")) {
            ps.setString(1, id);
            ps.setString(2, "name");
            ps.setString(3, name);
            ps.executeUpdate();
            if (common != null) {
                ps.setString(2, "common");
                ps.setString(3, common);
                ps.executeUpdate();
            }
        }
    }

    /** 400 {@code invalid} unless {@code familyId} is an active official family. */
    private static void requireFamily(Connection c, String familyId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM taxon WHERE id = ? AND rank = 'family'"
                + " AND source = 'official' AND active = 1")) {
            ps.setString(1, familyId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw CustomNames.invalid("Choose the species' family.");
                }
            }
        }
    }
}
