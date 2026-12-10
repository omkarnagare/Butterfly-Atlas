package com.butterflyatlas.app.updates;

import com.butterflyatlas.app.updates.UpdateViews.FoldedIn;
import com.butterflyatlas.app.updates.UpdateViews.GenusClash;
import com.butterflyatlas.app.updates.UpdateViews.GenusGone;
import com.butterflyatlas.app.updates.UpdateViews.Ref;
import com.butterflyatlas.app.updates.UpdateViews.SubspeciesToRename;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What an update did to custom genera and subspecies, for its result (custom species in their families, contract §7):
 * the steps' {@code custom.genus.folded}, {@code custom.genus.clash} and {@code custom.subspecies.rename} entries read
 * back with today's names, and the genera no longer in the list that still hold custom species.
 */
final class CustomGenera {

    static final String FOLDED = "custom.genus.folded";
    static final String CLASH = "custom.genus.clash";
    static final String SUBSPECIES = "custom.subspecies.rename";

    private static final ObjectMapper JSON = new ObjectMapper();

    private CustomGenera() {
    }

    /** The result's custom fields for a {@code change_log} payload. */
    static Map<String, Object> fields(Connection c, long updateId) throws SQLException {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("genusGone", genusGone(c));
        fields.put("foldedIn", foldedIn(c, updateId));
        fields.put("genusClash", genusClash(c, updateId));
        fields.put("subspeciesToRename", subspeciesToRename(c, updateId));
        return fields;
    }

    /** Every genus no longer in the list that still holds custom species, by name, with those species by name. */
    static List<GenusGone> genusGone(Connection c) throws SQLException {
        Map<Ref, List<Ref>> gone = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT g.id, g.name, g.common_name, s.id, s.name, s.common_name"
                + " FROM taxon g JOIN taxon s ON s.parent_id = g.id WHERE g.rank = 'genus' AND g.source = 'official'"
                + " AND g.active = 0 AND s.rank = 'species' AND s.source = 'manual' ORDER BY g.sort_key, g.id, s.sort_key, s.id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                gone.computeIfAbsent(new Ref(rs.getString(1), rs.getString(2), rs.getString(3)), k -> new ArrayList<>())
                        .add(new Ref(rs.getString(4), rs.getString(5), rs.getString(6)));
            }
        }
        List<GenusGone> list = new ArrayList<>();
        gone.forEach((genus, species) -> list.add(new GenusGone(genus, species)));
        return list;
    }

    /** The custom genera the update folded into official ones: into the genus as it is now, the species still there. */
    static List<FoldedIn> foldedIn(Connection c, long updateId) throws SQLException {
        List<FoldedIn> folded = new ArrayList<>();
        for (JsonNode e : entries(c, FOLDED, updateId)) {
            Optional<Ref> into = ref(c, e.path("into").asText());
            if (into.isEmpty()) {
                continue;
            }
            List<Ref> species = new ArrayList<>();
            for (JsonNode id : e.path("species")) {
                ref(c, id.asText()).ifPresent(species::add);
            }
            folded.add(new FoldedIn(new Ref(e.path("id").asText(), e.path("name").asText(), null), into.get(), species));
        }
        return folded;
    }

    /** The custom genera kept apart from an official genus of their name in another family (both still there). */
    static List<GenusClash> genusClash(Connection c, long updateId) throws SQLException {
        List<GenusClash> clashes = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode e : entries(c, CLASH, updateId)) {
            String id = e.path("id").asText();
            Optional<Ref> genus = ref(c, id);
            Optional<Ref> official = ref(c, e.path("official").asText());
            if (genus.isPresent() && official.isPresent() && seen.add(id)) {
                clashes.add(new GenusClash(genus.get(), official.get(), family(c, official.get().id())));
            }
        }
        return clashes;
    }

    /**
     * The custom subspecies whose species the update renamed or moved, once each, with the name suggested from the
     * species' name now and the subspecies' last word; one renamed to match already, or gone, is left out.
     */
    static List<SubspeciesToRename> subspeciesToRename(Connection c, long updateId) throws SQLException {
        Map<String, String> latest = new LinkedHashMap<>();
        for (JsonNode e : entries(c, SUBSPECIES, updateId)) {
            latest.remove(e.path("id").asText());
            latest.put(e.path("id").asText(), e.path("species").asText());
        }
        List<SubspeciesToRename> list = new ArrayList<>();
        for (Map.Entry<String, String> entry : latest.entrySet()) {
            Optional<Ref> custom = ref(c, entry.getKey());
            Optional<Ref> species = ref(c, entry.getValue());
            if (custom.isEmpty() || species.isEmpty()) {
                continue;
            }
            String name = custom.get().name();
            String suggested = species.get().name() + name.substring(name.lastIndexOf(' '));
            if (!suggested.equals(name)) {
                list.add(new SubspeciesToRename(custom.get(), species.get(), suggested));
            }
        }
        return list;
    }

    private static Optional<Ref> ref(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, name, common_name FROM taxon WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new Ref(rs.getString(1), rs.getString(2), rs.getString(3))) : Optional.empty();
            }
        }
    }

    /** The name of the family on a taxon's path. */
    private static String family(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT f.name FROM taxon t JOIN taxon f ON f.rank = 'family'"
                + " AND instr(t.ancestor_path, '/' || f.id || '/') > 0 WHERE t.id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static List<JsonNode> entries(Connection c, String kind, long updateId) throws SQLException {
        List<JsonNode> entries = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT payload_json FROM change_log WHERE kind = ?"
                + " AND json_extract(payload_json, '$.update') = ? ORDER BY id")) {
            ps.setString(1, kind);
            ps.setLong(2, updateId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    entries.add(JSON.readTree(rs.getString(1)));
                }
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("An update's entry cannot be read", e);
        }
        return entries;
    }
}
