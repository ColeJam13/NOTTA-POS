-- V10: the counters that hand out IDs catch up with the demo data.
--
-- PostgreSQL gives a new row its ID from a counter (a "sequence"), one counter per
-- table. The counter only moves when it is asked for a number. A row that is inserted
-- WITH an ID, as peach-blossom-seed-data.sql does in five tables, does not ask, so the
-- counter still stands at 1. The first row added afterwards is given ID 1, which is
-- taken, and is refused with "duplicate key".
--
-- For each of the five tables this moves the counter to one past the highest ID there.
--   - An empty table (every new database): the counter stays where it is.
--   - A counter that is already ahead: it stays where it is. It is never moved BACK.
--     Back would mean handing out an ID that a deleted row once had, and an old order
--     that still names that ID would then point at the wrong thing.
--
-- No row is changed. The seed file now does the same at its own end, because on a new
-- database it is loaded after this has run. Both are needed; see DatabaseMigrationTest.
--
-- DO $$ ... $$ is a small program run once, inside the database. It is one here so that
-- the rule is written once and not five times.

DO $$
DECLARE
    seeded  record;
    counter text;
    highest bigint;     -- the highest ID in the table, or 0 if it is empty
    upcoming bigint;    -- the ID the counter would hand out next, as it stands
BEGIN
    FOR seeded IN
        SELECT * FROM (VALUES
            ('prep_stations',             'prep_station_id'),
            ('modifier_groups',           'modifier_group_id'),
            ('modifiers',                 'modifier_id'),
            ('menu_items',                'menu_item_id'),
            ('menu_item_modifier_groups', 'menu_item_modifier_group_id')
        ) AS list (table_name, id_column)
    LOOP
        -- Ask PostgreSQL which counter belongs to the column, rather than guess its name
        counter := pg_get_serial_sequence(seeded.table_name, seeded.id_column);

        EXECUTE format('SELECT coalesce(max(%I), 0) FROM %I', seeded.id_column, seeded.table_name) INTO highest;

        -- is_called: has last_value been handed out already? If so the next one is one higher.
        EXECUTE format('SELECT CASE WHEN is_called THEN last_value + 1 ELSE last_value END FROM %s', counter) INTO upcoming;

        -- "false" means: hand out exactly this number next.
        -- greatest() is what keeps a counter that is already ahead where it is.
        PERFORM setval(counter, greatest(highest + 1, upcoming), false);
    END LOOP;
END $$;
