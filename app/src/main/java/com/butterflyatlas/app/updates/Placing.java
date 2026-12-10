package com.butterflyatlas.app.updates;

import com.butterflyatlas.app.db.ChangeLog;
import com.butterflyatlas.app.taxa.Placement;
import com.butterflyatlas.app.taxa.TaxonSnapshot;
import com.butterflyatlas.app.taxa.TaxonViews.Crumb;
import com.butterflyatlas.app.updates.UpdateViews.NewGenus;
import com.butterflyatlas.app.updates.UpdateViews.NewGenusPlaced;
import com.butterflyatlas.app.updates.UpdateViews.Placed;
import com.butterflyatlas.app.updates.UpdateViews.Ref;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The one-time placement of custom species in their genera (custom species in their families, contract §6), as a
 * {@code place} update of the same engine: Apply makes the new genera (where the user chose) and the update; the plan
 * moves each custom species' live photos from {@code images/Custom_additions/} into its genus' folder, file names kept
 * (a taken target pauses it); after the moves the switch-over puts each species under its genus, logs the photo moves,
 * removes the species' old folders and Custom additions' own when empty (a stray file keeps it: {@code keptFolders})
 * and logs {@code custom.placed} with the result.
 */
final class Placing {

    static final String LOGGED = "custom.placed";
    /** The genera Apply made for a placement: {@code {"update": id, "genera": [ids]}}. */
    static final String GENERA = "custom.place.genera";

    private Placing() {
    }

    /** A custom species still under Custom additions and the genus its name finds (null when none does yet). */
    record Unplaced(String id, String name, String common, String familyId, String genusName, String genusId) {
    }

    /** The custom species under Custom additions, by name, each with the genus its first word finds. */
    static List<Unplaced> unplaced(Connection c) throws SQLException {
        List<Unplaced> found = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, name, common_name, family_id FROM taxon WHERE parent_id = ?"
                + " AND rank = 'species' AND source = 'manual' ORDER BY sort_key, id")) {
            ps.setString(1, Placement.additionsId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    found.add(new Unplaced(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            Placement.genusName(rs.getString(2)), null));
                }
            }
        }
        List<Unplaced> withGenus = new ArrayList<>();
        for (Unplaced u : found) {
            Optional<Placement.Genus> genus = Placement.find(c, u.genusName());
            withGenus.add(new Unplaced(u.id(), u.name(), u.common(), u.familyId(), u.genusName(),
                    genus.map(Placement.Genus::id).orElse(null)));
        }
        return withGenus;
    }

    /**
     * The genera no custom species' name finds yet, by name: the family of its first species (null when that family is no
     * longer an active family of the list, so the user is asked) and the species named so.
     */
    static List<NewGenus> newGenera(Connection c, List<Unplaced> unplaced) throws SQLException {
        Map<String, List<Unplaced>> byGenus = new LinkedHashMap<>();
        for (Unplaced u : unplaced) {
            if (u.genusId() == null) {
                byGenus.computeIfAbsent(u.genusName(), k -> new ArrayList<>()).add(u);
            }
        }
        List<NewGenus> genera = new ArrayList<>();
        for (Map.Entry<String, List<Unplaced>> entry : byGenus.entrySet()) {
            Ref family = null;
            for (Unplaced u : entry.getValue()) {
                family = activeFamily(c, u.familyId());
                if (family != null) {
                    break;
                }
            }
            genera.add(new NewGenus(entry.getKey(), family, entry.getValue().stream()
                    .map(u -> new Ref(u.id(), u.name(), u.common())).toList()));
        }
        genera.sort(Comparator.comparing(g -> g.genus().toLowerCase(Locale.ROOT)));
        return genera;
    }

    private static Ref activeFamily(Connection c, String id) throws SQLException {
        if (id == null) {
            return null;
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT id, name, common_name FROM taxon WHERE id = ? AND rank = 'family'"
                + " AND source = 'official' AND active = 1")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Ref(rs.getString(1), rs.getString(2), rs.getString(3)) : null;
            }
        }
    }

    /** The live photos of the custom species under Custom additions. */
    static int photos(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM image i JOIN taxon t ON t.id = i.taxon_id"
                + " WHERE i.deleted_at IS NULL AND t.parent_id = ? AND t.rank = 'species' AND t.source = 'manual'")) {
            ps.setString(1, Placement.additionsId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /**
     * The tree with every custom species under Custom additions put under the genus its name finds (one no genus finds
     * stays where it is).
     */
    private static Tree placedTree(Tree tree, List<Unplaced> unplaced) {
        Tree after = tree.copy();
        for (Unplaced u : unplaced) {
            if (u.genusId() != null && after.has(u.genusId())) {
                Tree.Node species = after.get(u.id());
                species.parentId = u.genusId();
                species.familyId = after.get(u.genusId()).familyId != null ? after.get(u.genusId()).familyId
                        : familyOf(after, u.genusId());
            }
        }
        return after;
    }

    private static String familyOf(Tree tree, String id) {
        for (String a : tree.lineage(id)) {
            if ("family".equals(tree.get(a).rank)) {
                return a;
            }
        }
        return null;
    }

    /** The plan of the placement, inside the caller's transaction: its moves written from {@code firstSeq} on. */
    static UpdatePlanner.Plan plan(Connection c, Path data, UpdateStore.Row update, int firstSeq) throws SQLException {
        Model model = Model.load(c);
        List<Unplaced> unplaced = unplaced(c);
        Tree after = placedTree(model.tree(), unplaced);
        Set<String> moving = new LinkedHashSet<>();
        unplaced.stream().filter(u -> u.genusId() != null).forEach(u -> moving.add(u.id()));
        List<Step.Moved> moves = new ArrayList<>();
        for (Model.Live p : model.live()) {
            if (moving.contains(p.taxonId())) {
                String rel = after.folder(p.taxonId()) + p.fileName();
                if (!rel.equals(p.relPath())) {
                    moves.add(new Step.Moved(p.id(), p.taxonId(), p.relPath(), rel, p.fileName(), p.number()));
                }
            }
        }
        moves.sort(Comparator.comparingLong(Step.Moved::imageId));
        UpdatePlanner.Conflict conflict = UpdatePlanner.conflict(data, moves);
        if (conflict != null) {
            return new UpdatePlanner.Plan(List.of(), conflict);
        }
        UpdatePlanner.write(c, update.id(), update.step(), firstSeq, moves, Map.of());
        return new UpdatePlanner.Plan(moves, null);
    }

    /** A placement switched over: the species placed and the folders to remove when empty (logged by the caller). */
    record Switched(int species, List<String> oldFolders) {
    }

    /**
     * The switch-over of the placement, inside the caller's transaction: each custom species under its genus (path and
     * family following it), the photo moves logged, custom genera left without species removed.
     */
    static Switched switchOver(Connection c, UpdateStore.Row update, Instant now) throws SQLException {
        Tree tree = Tree.load(c);
        List<Unplaced> unplaced = unplaced(c);
        Tree after = placedTree(tree, unplaced);
        Set<String> folders = new LinkedHashSet<>(SwitchOver.oldFolders(c, update.id(), update.step()));
        int species = 0;
        try (PreparedStatement ps = c.prepareStatement("UPDATE taxon SET parent_id = ?, ancestor_path = ?, family_id = ?"
                + " WHERE id = ?")) {
            for (Unplaced u : unplaced) {
                if (u.genusId() == null) {
                    continue; // no genus finds it (none was given): it stays in Custom additions
                }
                folders.add(tree.folder(u.id()));
                Tree.Node n = after.get(u.id());
                ps.setString(1, n.parentId);
                ps.setString(2, after.ancestorPath(u.id()));
                ps.setString(3, n.familyId);
                ps.setString(4, u.id());
                ps.addBatch();
                species++;
            }
            ps.executeBatch();
        }
        if (tree.has(Placement.additionsId())) {
            folders.add("images/" + tree.get(Placement.additionsId()).folderName() + "/");
        }
        List<Map<String, ?>> moved = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT m.image_id, i.taxon_id, m.old_rel, m.new_rel FROM taxonomy_move m"
                + " LEFT JOIN image i ON i.id = m.image_id WHERE m.update_id = ? AND m.done = 1 ORDER BY m.seq")) {
            ps.setLong(1, update.id());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    moved.add(ChangeLog.payload("id", rs.getLong(1), "taxonId", rs.getString(2), "fromPath", rs.getString(3),
                            "toPath", rs.getString(4), "update", update.id()));
                }
            }
        }
        ChangeLog.recordAll(c, now, ChangeLog.MOVE, moved);
        for (String id : genera(c, update.id())) {
            String folder = Placement.removeGenusIfEmpty(c, id, now);
            if (folder != null) {
                folders.add(folder);
            }
        }
        List<String> deepestFirst = new ArrayList<>();
        for (String folder : folders) {
            for (String f : withParents(folder)) {
                if (!deepestFirst.contains(f)) {
                    deepestFirst.add(f);
                }
            }
        }
        return new Switched(species, deepestFirst);
    }

    /** {@code folder} and its parents below {@code images/}. */
    private static List<String> withParents(String folder) {
        return Folders.parents(folder + "x");
    }

    /** The genera Apply made for the placement {@code updateId}. */
    static List<String> genera(Connection c, long updateId) throws SQLException {
        List<String> ids = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT j.value FROM change_log l, json_each(l.payload_json, '$.genera') j"
                + " WHERE l.kind = ? AND json_extract(l.payload_json, '$.update') = ? ORDER BY l.id, j.key")) {
            ps.setString(1, GENERA);
            ps.setLong(2, updateId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getString(1));
                }
            }
        }
        return ids;
    }

    /** What the placement did, for its result: the species placed and the new genera still there, with where each is. */
    static Placed placed(Connection c, long updateId, int species) throws SQLException {
        TaxonSnapshot snapshot = TaxonSnapshot.load(c);
        List<NewGenusPlaced> genera = new ArrayList<>();
        for (String id : genera(c, updateId)) {
            Optional<TaxonSnapshot.Row> row = snapshot.find(id);
            if (row.isEmpty()) {
                continue;
            }
            List<Crumb> under = new ArrayList<>();
            List<TaxonSnapshot.Row> ancestors = snapshot.ancestors(row.get());
            for (TaxonSnapshot.Row a : ancestors.subList(1, ancestors.size())) {
                under.add(new Crumb(a.id(), a.rank(), a.name(), a.common()));
            }
            genera.add(new NewGenusPlaced(new Ref(id, row.get().name(), row.get().common()), under));
        }
        return new Placed(species, genera);
    }
}
