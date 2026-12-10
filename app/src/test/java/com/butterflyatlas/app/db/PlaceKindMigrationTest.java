package com.butterflyatlas.app.db;

import com.butterflyatlas.app.taxonomy.BundleLoader;
import com.butterflyatlas.app.testing.TestBundles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V19 (custom species in their families, contract §2): {@code taxonomy_update.kind} gains {@code 'place'}. The table is
 * rebuilt with every row and column copied, its unique index made again, and {@code taxonomy_move} keeps its rows,
 * pointing at the same ids; nothing else changes.
 */
class PlaceKindMigrationTest {

    /** Everything but the two rebuilt tables and Flyway's own. */
    private static final String SCHEMA = "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE tbl_name NOT IN"
            + " ('taxonomy_update', 'taxonomy_move', 'flyway_schema_history', 'sqlite_sequence') ORDER BY type, name";
    private static final String UPDATES = "SELECT * FROM taxonomy_update ORDER BY id";
    private static final String MOVES = "SELECT * FROM taxonomy_move ORDER BY update_id, step_version, seq";

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve(Database.FILE_NAME);
    }

    /** A version 18 library with a bundle update done, a match done and a paused bundle update with moves of each. */
    private Database version18Library() {
        Database v18 = Database.open(file(), "18");
        BundleLoader.load(v18, TestBundles.fixture().newest(), TestBundles.CLOCK);
        TestBundles.addImage(v18, "A5");
        v18.write(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("INSERT INTO taxonomy_update (kind, from_version, to_version, step_version, custom_id,"
                        + " official_id, stage, state, notice_code, notice, total, done, started_at, finished_at) VALUES"
                        + " ('bundle', '2026-01-01', '2026-02-01', '2026-02-01', NULL, NULL, 'switch', 'done', NULL, NULL, 3, 3,"
                        + " '2026-10-01T08:00:00Z', '2026-10-01T08:01:00Z'),"
                        + " ('match', '2026-02-01', '2026-02-01', '2026-02-01', 'U1', 'A15', 'switch', 'done', NULL, NULL, 1, 1,"
                        + " '2026-10-02T08:00:00Z', '2026-10-02T08:01:00Z'),"
                        + " ('bundle', '2026-02-01', '2026-03-01', '2026-03-01', NULL, NULL, 'moves', 'paused', 'drive_gone',"
                        + " 'The drive is gone.', 2, 1, '2026-10-03T08:00:00Z', NULL)");
                st.executeUpdate("INSERT INTO taxonomy_move (update_id, step_version, seq, image_id, old_rel, new_rel,"
                        + " new_file_name, new_number, done) VALUES"
                        + " (1, '2026-02-01', 1, 1, 'images/a/A_01.jpg', 'images/b/A_01.jpg', 'A_01.jpg', NULL, 1),"
                        + " (1, '2026-02-01', 2, 7, 'images/a/B_01.jpg', 'images/b/B_02.jpg', 'B_02.jpg', 2, 1),"
                        + " (3, '2026-03-01', 1, 1, 'images/b/A_01.jpg', 'images/c/A_01.jpg', 'A_01.jpg', NULL, 0)");
                // an id given and gone: AUTOINCREMENT never gives it again
                st.executeUpdate("UPDATE sqlite_sequence SET seq = 9 WHERE name = 'taxonomy_update'");
            }
            return null;
        });
        return v18;
    }

    private static List<String> rows(Database db, String sql) {
        return db.read(c -> {
            List<String> rows = new ArrayList<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                ResultSetMetaData meta = rs.getMetaData();
                while (rs.next()) {
                    StringBuilder row = new StringBuilder();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        row.append(i > 1 ? "|" : "").append(rs.getString(i));
                    }
                    rows.add(row.toString());
                }
            }
            return rows;
        });
    }

    private static void sql(Database db, String sql) {
        db.write(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate(sql);
            }
            return null;
        });
    }

    @Test
    void everyUpdateAndMoveIsKeptWithItsIdAndNothingElseChanges() {
        Database v18 = version18Library();
        List<String> updates = rows(v18, UPDATES);
        List<String> moves = rows(v18, MOVES);
        List<String> schema = rows(v18, SCHEMA);
        List<String> taxa = rows(v18, "SELECT * FROM taxon ORDER BY id");
        List<String> columns = rows(v18, "SELECT name, type, \"notnull\", dflt_value, pk FROM pragma_table_info('taxonomy_move')");

        Database db = Database.open(file());

        assertThat(Database.newestSchemaVersion(file())).hasValue(19);
        assertThat(rows(db, UPDATES)).isEqualTo(updates).hasSize(3);
        assertThat(rows(db, MOVES)).isEqualTo(moves).hasSize(3);
        assertThat(rows(db, SCHEMA)).as("every other table, index and trigger as it was").isEqualTo(schema);
        assertThat(rows(db, "SELECT * FROM taxon ORDER BY id")).isEqualTo(taxa);
        assertThat(rows(db, "SELECT name, type, \"notnull\", dflt_value, pk FROM pragma_table_info('taxonomy_move')"))
                .isEqualTo(columns);
        assertThat(rows(db, "SELECT name FROM sqlite_master WHERE tbl_name IN ('taxonomy_update', 'taxonomy_move')"
                + " AND type = 'index' AND sql IS NOT NULL ORDER BY name")).containsExactly("taxonomy_move_open",
                "taxonomy_update_one");
        assertThat(rows(db, "SELECT name FROM sqlite_master WHERE name LIKE '%v19%'")).isEmpty();
        assertThat(rows(db, "PRAGMA foreign_key_check")).isEmpty();
    }

    @Test
    void aPlacementCanBeRecordedAndTheOldRulesStillHold() {
        version18Library();
        Database db = Database.open(file());

        assertThatThrownBy(() -> sql(db, "INSERT INTO taxonomy_update (kind, from_version, to_version, step_version, stage,"
                + " state, started_at) VALUES ('place', '2026-03-01', '2026-03-01', '2026-03-01', 'plan', 'running',"
                + " '2026-10-04T08:00:00Z')")).as("one running or paused at a time, as before")
                .hasStackTraceContaining("UNIQUE");
        sql(db, "UPDATE taxonomy_update SET state = 'done' WHERE id = 3");
        sql(db, "INSERT INTO taxonomy_update (kind, from_version, to_version, step_version, stage, state, started_at) VALUES"
                + " ('place', '2026-03-01', '2026-03-01', '2026-03-01', 'plan', 'running', '2026-10-04T08:00:00Z')");
        assertThat(rows(db, "SELECT id, kind FROM taxonomy_update WHERE kind = 'place'")).as("past every id ever given")
                .containsExactly("10|place");
        assertThatThrownBy(() -> sql(db, "INSERT INTO taxonomy_update (kind, from_version, to_version, step_version, stage,"
                + " state, started_at) VALUES ('other', 'a', 'a', 'a', 'plan', 'done', 'x')")).hasStackTraceContaining("CHECK");
        assertThatThrownBy(() -> sql(db, "INSERT INTO taxonomy_move (update_id, step_version, seq, image_id, old_rel, new_rel,"
                + " new_file_name) VALUES (99, 'v', 1, 1, 'a', 'b', 'b')")).as("a move still needs its update")
                .hasStackTraceContaining("FOREIGN KEY");
        sql(db, "INSERT INTO taxonomy_move (update_id, step_version, seq, image_id, old_rel, new_rel, new_file_name) VALUES"
                + " (10, '2026-03-01', 1, 1, 'a', 'b', 'b')");
    }
}
