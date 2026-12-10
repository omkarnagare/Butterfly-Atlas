package com.butterflyatlas.app.taxa;

import com.butterflyatlas.app.AtlasException;
import com.butterflyatlas.app.ErrorCodes;
import com.butterflyatlas.app.db.ChangeLog;
import com.butterflyatlas.app.photos.FileNames;
import com.butterflyatlas.app.taxa.TaxonViews.Crumb;
import com.butterflyatlas.app.taxonomy.BundleLoader;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Where a custom species goes (custom species in their families, contract §1, §3, §4; design E1, E2): in its genus, named
 * by the first word of its name: an active official genus, else a custom genus of that name, else a new custom genus
 * made with it under the subfamily (and tribe) the user chooses. A custom genus is a {@code taxon} row of rank genus,
 * source manual, numbered {@code U<n>} with the custom species and never given again; it is removed in the write that
 * leaves it without species. While any custom species is still under Custom additions the library is unplaced, and new
 * custom species go there the old way until the one-time placement has run.
 */
public final class Placement {

    public static final String GROUP = "butterflies";
    /** The change log's kinds for a custom genus made and removed. */
    public static final String GENUS_ADDED = "custom.genus.added";
    public static final String GENUS_REMOVED = "custom.genus.removed";
    /** The change log's kind of a custom species added (its {@code id} counts for the numbering). */
    static final String SPECIES_ADDED = "taxon.add";

    /** A genus a custom species can go in: official or custom, with its family and path. */
    public record Genus(String id, String name, String familyId, String path, boolean custom) {
    }

    /** Where a new custom genus goes: its parent (tribe, subfamily, or a family with no subfamilies), path and family. */
    public record Parent(String id, String path, String familyId) {
    }

    /**
     * The check's answer of where a name would go: its genus, whether that is new, and the path family → genus ([] for
     * a new genus); {@code unplaced} (true, else left out) while the library is unplaced: the old way, no path.
     */
    public record View(String genus, boolean newGenus, List<Crumb> path,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Boolean unplaced) {
    }

    private Placement() {
    }

    /** {@code U:butterflies}. */
    public static String additionsId() {
        return BundleLoader.additionsId(GROUP);
    }

    /** The genus word of a custom species' name (already normalised): its first word. */
    public static String genusName(String name) {
        int space = name.indexOf(' ');
        return space < 0 ? name : name.substring(0, space);
    }

    /** Whether no custom species is under Custom additions (worked out each time; nothing stored). */
    public static boolean placed(Connection c) throws SQLException {
        return unplacedCount(c) == 0;
    }

    /** How many custom species are still under Custom additions. */
    public static int unplacedCount(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM taxon WHERE parent_id = ? AND rank = 'species'"
                + " AND source = 'manual'")) {
            ps.setString(1, additionsId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** The active official genus named {@code name} (the first by id when two are), else the custom genus of that name. */
    public static Optional<Genus> find(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT g.id, g.name, coalesce(g.family_id, (SELECT f.id FROM taxon f"
                + " WHERE f.rank = 'family' AND instr(g.ancestor_path, '/' || f.id || '/') > 0)), g.ancestor_path,"
                + " g.source = 'manual' FROM taxon g WHERE g.rank = 'genus' AND g.name = ?"
                + " AND ((g.source = 'official' AND g.active = 1) OR g.source = 'manual')"
                + " ORDER BY g.source = 'manual', length(g.id), g.id LIMIT 1")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Genus(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5) == 1)) : Optional.empty();
            }
        }
    }

    /** The genus {@code id} (official, active or not, or custom), if it is one. */
    public static Optional<Genus> genus(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT g.id, g.name, coalesce(g.family_id, (SELECT f.id FROM taxon f"
                + " WHERE f.rank = 'family' AND instr(g.ancestor_path, '/' || f.id || '/') > 0)), g.ancestor_path,"
                + " g.source = 'manual' FROM taxon g WHERE g.id = ? AND g.rank = 'genus'")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Genus(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5) == 1)) : Optional.empty();
            }
        }
    }

    /**
     * Where a new genus named {@code genus} goes, from the user's choice: the family (an active official family, else 400
     * {@code invalid}), then its subfamily when it has any (400 {@code place_needed} without one, {@code bad_place} for one
     * not of that family), then a tribe of that subfamily or none ("Not sure": directly under the subfamily;
     * {@code bad_place} for one not of it). A family with no subfamilies takes the genus itself.
     */
    public static Parent parentForNew(Connection c, String genus, String familyId, String subfamilyId, String tribeId)
            throws SQLException {
        if (blank(familyId)) {
            throw placeNeeded("Choose the family for the new genus " + genus + ".");
        }
        Optional<String[]> family = official(c, familyId, "family", null);
        if (family.isEmpty()) {
            throw new AtlasException(AtlasException.Kind.INVALID, ErrorCodes.INVALID, "Choose the species' family.");
        }
        String familyName = family.get()[0];
        boolean hasSubfamilies = hasChildren(c, familyId, "subfamily");
        if (!hasSubfamilies) {
            if (!blank(subfamilyId) || !blank(tribeId)) {
                throw badPlace(familyName + " has no subfamilies.");
            }
            return new Parent(familyId, family.get()[1], familyId);
        }
        if (blank(subfamilyId)) {
            throw placeNeeded("Choose the subfamily for the new genus " + genus + ".");
        }
        Optional<String[]> subfamily = official(c, subfamilyId, "subfamily", familyId);
        if (subfamily.isEmpty()) {
            throw badPlace("That subfamily is not in " + familyName + ".");
        }
        if (blank(tribeId)) {
            return new Parent(subfamilyId, subfamily.get()[1], familyId);
        }
        Optional<String[]> tribe = official(c, tribeId, "tribe", subfamilyId);
        if (tribe.isEmpty()) {
            throw badPlace("That tribe is not in " + subfamily.get()[0] + ".");
        }
        return new Parent(tribeId, tribe.get()[1], familyId);
    }

    /**
     * Makes the custom genus {@code id} named {@code name} under {@code parent}, with its search row, and logs
     * {@code custom.genus.added}.
     */
    public static void addGenus(Connection c, String id, String name, Parent parent, Instant now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO taxon (id, parent_id, rank, name, common_name, group_key,"
                + " source, inat_id, ancestor_path, folder_name, active, sort_key, family_id)"
                + " VALUES (?, ?, 'genus', ?, NULL, ?, 'manual', NULL, ?, ?, 1, ?, ?)")) {
            ps.setString(1, id);
            ps.setString(2, parent.id());
            ps.setString(3, name);
            ps.setString(4, GROUP);
            ps.setString(5, parent.path() + id + "/");
            ps.setString(6, FileNames.safe(name));
            ps.setString(7, name.toLowerCase(Locale.ROOT));
            ps.setString(8, parent.familyId());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO taxon_fts (taxon_id, kind, text) VALUES (?, 'name', ?)")) {
            ps.setString(1, id);
            ps.setString(2, name);
            ps.executeUpdate();
        }
        ChangeLog.record(c, now, GENUS_ADDED, ChangeLog.payload("id", id, "name", name, "parentId", parent.id(),
                "familyId", parent.familyId()));
    }

    /**
     * Removes the custom genus {@code id} when no taxon is left under it (its row, search rows and words; logged
     * {@code custom.genus.removed}); returns its folder (relative to the data folder) for the caller to remove once the
     * write has committed, or null when nothing was removed.
     */
    public static String removeGenusIfEmpty(Connection c, String id, Instant now) throws SQLException {
        if (id == null) {
            return null;
        }
        String name;
        try (PreparedStatement ps = c.prepareStatement("SELECT name FROM taxon WHERE id = ? AND rank = 'genus'"
                + " AND source = 'manual' AND NOT EXISTS (SELECT 1 FROM taxon k WHERE k.parent_id = taxon.id)")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                name = rs.getString(1);
            }
        }
        TaxonSnapshot snapshot = TaxonSnapshot.load(c);
        String folder = snapshot.directory(snapshot.find(id).orElseThrow());
        for (String sql : new String[] {"DELETE FROM taxon_synonym WHERE taxon_id = ?", "DELETE FROM taxon_fts WHERE taxon_id = ?",
                "DELETE FROM taxon WHERE id = ?"}) {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
        }
        ChangeLog.record(c, now, GENUS_REMOVED, ChangeLog.payload("id", id, "name", name));
        return folder;
    }

    /**
     * The highest custom number ever given: custom species and genera in the library, and those added and gone since
     * (change_log; a taxonomy update's {@code taxon.add} of an official {@code A…} id does not count).
     */
    public static long lastNumber(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT max(n) FROM ("
                + "SELECT CAST(substr(id, 2) AS INTEGER) AS n FROM taxon WHERE id GLOB 'U[0-9]*'"
                + " UNION ALL SELECT CAST(substr(json_extract(payload_json, '$.id'), 2) AS INTEGER) FROM change_log"
                + " WHERE kind IN (?, ?) AND json_extract(payload_json, '$.id') GLOB 'U[0-9]*')")) {
            ps.setString(1, SPECIES_ADDED);
            ps.setString(2, GENUS_ADDED);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /**
     * Where {@code name} would go (the check's answer): its genus' path family → genus, or a new genus; while the
     * library is unplaced, the old way ({@code unplaced}). For a rename ({@code id} given), a name keeping the genus word
     * of the species' own genus stays in it, even one no longer in the list.
     */
    public static View view(Connection c, String name, String id) throws SQLException {
        String genusName = genusName(name);
        Optional<Genus> genus = own(c, id, genusName).or(() -> found(c, genusName));
        if (!placed(c)) {
            return new View(genusName, genus.isEmpty(), List.of(), true);
        }
        if (genus.isEmpty()) {
            return new View(genusName, true, List.of(), null);
        }
        TaxonSnapshot snapshot = TaxonSnapshot.load(c);
        TaxonSnapshot.Row row = snapshot.find(genus.get().id()).orElseThrow();
        List<Crumb> path = new ArrayList<>();
        List<TaxonSnapshot.Row> ancestors = snapshot.ancestors(row);
        for (TaxonSnapshot.Row a : ancestors.subList(1, ancestors.size())) {
            path.add(new Crumb(a.id(), a.rank(), a.name(), a.common()));
        }
        path.add(new Crumb(row.id(), row.rank(), row.name(), row.common()));
        return new View(genusName, false, path, null);
    }

    /** The genus the species {@code id} is in when its name is {@code genusName} (a rename keeping the genus word). */
    public static Optional<Genus> own(Connection c, String id, String genusName) throws SQLException {
        if (id == null) {
            return Optional.empty();
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT parent_id FROM taxon WHERE id = ? AND rank = 'species'")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return genus(c, rs.getString(1)).filter(g -> g.name().equals(genusName));
            }
        }
    }

    private static Optional<Genus> found(Connection c, String genusName) {
        try {
            return find(c, genusName);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 400 {@code place_needed}: what to choose for a new genus. */
    public static AtlasException placeNeeded(String message) {
        return new AtlasException(AtlasException.Kind.INVALID, ErrorCodes.PLACE_NEEDED, message);
    }

    /** 400 {@code bad_place}: a choice that does not fit (a subfamily not of the family, …). */
    public static AtlasException badPlace(String message) {
        return new AtlasException(AtlasException.Kind.INVALID, ErrorCodes.BAD_PLACE, message);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** An active official taxon of {@code rank} (under {@code parentId} when given): its name and path. */
    private static Optional<String[]> official(Connection c, String id, String rank, String parentId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT name, ancestor_path FROM taxon WHERE id = ? AND rank = ?"
                + " AND source = 'official' AND active = 1 AND (? IS NULL OR parent_id = ?)")) {
            ps.setString(1, id);
            ps.setString(2, rank);
            ps.setString(3, parentId);
            ps.setString(4, parentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new String[] {rs.getString(1), rs.getString(2)}) : Optional.empty();
            }
        }
    }

    private static boolean hasChildren(Connection c, String parentId, String rank) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM taxon WHERE parent_id = ? AND rank = ?"
                + " AND source = 'official' AND active = 1 LIMIT 1")) {
            ps.setString(1, parentId);
            ps.setString(2, rank);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
}
