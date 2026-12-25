CREATE TABLE entries (
    id TEXT PRIMARY KEY NOT NULL CHECK (length(id) BETWEEN 1 AND 64),
    kind TEXT NOT NULL CHECK (kind IN ('expense', 'income', 'transfer')),
    cents INTEGER NOT NULL CHECK (cents BETWEEN 1 AND 99999999999),
    note TEXT NOT NULL CHECK (length(note) <= 120),
    time INTEGER NOT NULL
) STRICT;
CREATE INDEX entries_time ON entries(time);
CREATE TABLE budgets (
    start INTEGER NOT NULL,
    once INTEGER NOT NULL CHECK (once IN (0,1)),
    cents INTEGER NOT NULL CHECK (cents BETWEEN 0 AND 99999999999),
    PRIMARY KEY (start, once)
) STRICT;
PRAGMA user_version = 1;
