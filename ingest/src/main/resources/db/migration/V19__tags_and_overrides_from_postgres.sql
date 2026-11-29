-- The bot's two small tables, moved here from Postgres so the project needs
-- only ClickHouse. Both are a handful of rows, rarely edited.
--
-- ReplacingMergeTree(updated_at, is_deleted), read with FINAL: an edit is a
-- new row for the same key, and a delete is a row with is_deleted = 1, which
-- FINAL drops. That keeps every write a plain INSERT (no ALTER/DELETE grants).
CREATE TABLE IF NOT EXISTS country_days_tracker_bot.tags
(
    `name`       String,
    `expires_at` Nullable(DateTime('UTC')),
    `updated_at` DateTime64(3, 'UTC') DEFAULT now64(3),
    `is_deleted` UInt8 DEFAULT 0
)
ENGINE = ReplacingMergeTree(updated_at, is_deleted)
ORDER BY name;

CREATE TABLE IF NOT EXISTS country_days_tracker_bot.locality_overrides
(
    `from_locality` String,
    `to_locality`   String,
    `updated_at`    DateTime64(3, 'UTC') DEFAULT now64(3),
    `is_deleted`    UInt8 DEFAULT 0
)
ENGINE = ReplacingMergeTree(updated_at, is_deleted)
ORDER BY from_locality;

-- The Postgres contents on 2026-11-29: no tags, one override.
INSERT INTO country_days_tracker_bot.locality_overrides (from_locality, to_locality)
VALUES ('Chiang_Mai_City_Municipality', 'Chiang_Mai');
