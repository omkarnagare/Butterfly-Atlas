-- Butterfly Atlas: custom species in their families (docs/superpowers/specs/2026-12-10-custom-species-in-families-contract.md
-- §2). taxonomy_update.kind gains 'place': the one-time move of custom species from Custom additions into their genera
-- runs through the update engine. SQLite cannot change a CHECK in place, so taxonomy_update is rebuilt with every row and
-- column copied (ids kept) and its unique index made again.
--
-- Flyway runs this in one transaction, where PRAGMA foreign_keys cannot be turned off, and taxonomy_move refers to
-- taxonomy_update: dropping the parent while its child rows exist would fail. So taxonomy_move's rows are put aside,
-- the table dropped and made again exactly as V9 made it (its index too), and its rows copied back: update_id keeps
-- pointing at the same ids. Nothing else changes.

CREATE TABLE taxonomy_update_v19 (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    kind          TEXT NOT NULL CHECK (kind IN ('bundle', 'match', 'place')),
    from_version  TEXT NOT NULL,          -- the library's version when Apply was chosen
    to_version    TEXT NOT NULL,          -- the newest bundle (a match or a placement: the library's version)
    step_version  TEXT NOT NULL,          -- the bundle being applied now (a match or a placement: the library's version)
    custom_id     TEXT,                   -- a match: the custom species (no FK: it is deleted by the merge)
    official_id   TEXT,                   -- a match: the official species
    stage         TEXT NOT NULL CHECK (stage IN ('plan', 'moves', 'switch')),
    state         TEXT NOT NULL CHECK (state IN ('running', 'paused', 'done')),
    notice_code   TEXT,                   -- while paused: why (drive_gone, drive_full, locked, target_exists, …)
    notice        TEXT,                   -- the plain words
    total         INTEGER NOT NULL DEFAULT 0,   -- moves of the whole update so far planned
    done          INTEGER NOT NULL DEFAULT 0,
    started_at    TEXT NOT NULL,
    finished_at   TEXT
);
INSERT INTO taxonomy_update_v19 (id, kind, from_version, to_version, step_version, custom_id, official_id, stage, state,
                                 notice_code, notice, total, done, started_at, finished_at)
SELECT id, kind, from_version, to_version, step_version, custom_id, official_id, stage, state, notice_code, notice, total,
       done, started_at, finished_at
FROM taxonomy_update;
-- The next id stays past every id ever given (as AUTOINCREMENT keeps it).
UPDATE sqlite_sequence SET seq = max(seq, (SELECT seq FROM sqlite_sequence WHERE name = 'taxonomy_update'))
WHERE name = 'taxonomy_update_v19' AND EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'taxonomy_update');
INSERT INTO sqlite_sequence (name, seq) SELECT 'taxonomy_update_v19', seq FROM sqlite_sequence
WHERE name = 'taxonomy_update' AND NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'taxonomy_update_v19');

CREATE TABLE taxonomy_move_v19 AS SELECT * FROM taxonomy_move;
DROP TABLE taxonomy_move;
DROP TABLE taxonomy_update;
ALTER TABLE taxonomy_update_v19 RENAME TO taxonomy_update;
CREATE UNIQUE INDEX taxonomy_update_one ON taxonomy_update ((1)) WHERE state IN ('running', 'paused');

-- The file moves a step planned, in order; each is marked done as its photo's row follows its file.
CREATE TABLE taxonomy_move (
    update_id   INTEGER NOT NULL REFERENCES taxonomy_update (id),
    step_version TEXT NOT NULL,
    seq         INTEGER NOT NULL,
    image_id    INTEGER NOT NULL,         -- no FK: the record of what was planned
    old_rel     TEXT NOT NULL,
    new_rel     TEXT NOT NULL,
    new_file_name TEXT NOT NULL,
    new_number  INTEGER,                  -- null: the photo keeps its number (or has none)
    done        INTEGER NOT NULL DEFAULT 0 CHECK (done IN (0, 1)),
    PRIMARY KEY (update_id, step_version, seq)
);
INSERT INTO taxonomy_move (update_id, step_version, seq, image_id, old_rel, new_rel, new_file_name, new_number, done)
SELECT update_id, step_version, seq, image_id, old_rel, new_rel, new_file_name, new_number, done FROM taxonomy_move_v19;
DROP TABLE taxonomy_move_v19;
CREATE INDEX taxonomy_move_open ON taxonomy_move (update_id, done, seq);
