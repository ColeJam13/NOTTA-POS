package com.notapos.migration;

import com.notapos.testsupport.TestDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the Flyway migrations themselves: the two ways a database can
 * meet them, and that both end in the same place.
 *
 *   1. A database from BEFORE Flyway: it already has every table and real
 *      data, but no record of migrations. This is the owner's database. Flyway
 *      must mark it as "already at V1" (not run V1 against it), apply V2
 *      onwards, and lose nothing.
 *   2. A BRAND-NEW, empty database: Flyway must run every file from V1.
 *
 * WHY THIS IS ITS OWN TEST: every other database test starts from an empty
 * database, which is case 2. Case 1 only happens once in real life - the first
 * start after Flyway was adopted - and getting it wrong means the backend
 * refuses to start against a database full of orders.
 *
 * No Spring here: this drives Flyway directly with the same two settings the
 * app uses, read from application.properties so the test cannot drift from them.
 *
 * @author CJ
 */
class DatabaseMigrationTest {

    // Which PostgreSQL this is (16 unless the tests are told otherwise) is TestDatabase's to
    // say. The user name and password it sets are "test", which the helpers below type out.
    private static final PostgreSQLContainer postgres = TestDatabase.newContainer("postgres");

    private static boolean baselineOnMigrate;
    private static String baselineVersion;

    @BeforeAll
    static void startDatabaseAndReadSettings() throws IOException {
        postgres.start();

        Properties appSettings = new Properties();
        try (InputStream in = DatabaseMigrationTest.class.getResourceAsStream("/application.properties")) {
            appSettings.load(in);
        }
        baselineOnMigrate = Boolean.parseBoolean(appSettings.getProperty("spring.flyway.baseline-on-migrate"));
        baselineVersion = appSettings.getProperty("spring.flyway.baseline-version");
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    // Make an empty database inside the container and return its address
    private String newDatabase(String name) throws SQLException {
        try (Connection admin = DriverManager.getConnection(postgres.getJdbcUrl(), "test", "test");
             Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name);
            statement.execute("CREATE DATABASE " + name);
        }
        return postgres.getJdbcUrl().replaceFirst("/postgres(\\?|$)", "/" + name + "$1");
    }

    // Run Flyway the way the app does at start-up
    private void migrate(String jdbcUrl) {
        Flyway.configure()
                .dataSource(jdbcUrl, "test", "test")
                .baselineOnMigrate(baselineOnMigrate)
                .baselineVersion(baselineVersion)
                .load()
                .migrate();
    }

    // Run Flyway only as far as one version: a database as an earlier release left it
    private void migrateOnlyTo(String jdbcUrl, String version) {
        Flyway.configure()
                .dataSource(jdbcUrl, "test", "test")
                .baselineOnMigrate(baselineOnMigrate)
                .baselineVersion(baselineVersion)
                .target(version)
                .load()
                .migrate();
    }

    private void run(String jdbcUrl, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "test", "test");
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    // One value from one row
    private String value(String jdbcUrl, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "test", "test");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getString(1) : null;
        }
    }

    // Every row of a query, each row joined into one line of text
    private List<String> rows(String jdbcUrl, String sql) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "test", "test");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            while (result.next()) {
                StringBuilder line = new StringBuilder();
                for (int column = 1; column <= columns; column++) {
                    line.append(result.getString(column)).append(" | ");
                }
                lines.add(line.toString());
            }
        }
        return lines;
    }

    // The text of a migration file
    private String migrationFile(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/db/migration/" + name)) {
            assertNotNull(in, "missing migration file " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Build a database the way one looked before Flyway: all the tables, some
     * data, and no flyway_schema_history table.
     *
     * V1 was written from the structure of the owner's real database, so running
     * its SQL by hand (NOT through Flyway) gives exactly such a database.
     */
    private String databaseFromBeforeFlyway(String name) throws SQLException, IOException {
        String jdbcUrl = newDatabase(name);
        run(jdbcUrl, migrationFile("V1__baseline.sql"));

        // A table seeded the old way: the seed file never set is_quick_order, so it is NULL
        run(jdbcUrl, "INSERT INTO tables (table_number, seat_count, status, server_name, created_at) "
                + "VALUES ('W1', 2, 'occupied', 'CJ', now())");
        // A Quick Order made by the app, which does set the flag
        run(jdbcUrl, "INSERT INTO tables (table_number, seat_count, status, is_quick_order, created_at) "
                + "VALUES ('QO1', 0, 'available', true, now())");
        run(jdbcUrl, "INSERT INTO menu_items (name, price, category, is_active, created_at) "
                + "VALUES ('Chicken Cutty', 17.00, 'Savory', true, now())");
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, server_name, subtotal, tax, total, created_at) "
                + "VALUES (1, 'dine_in', 'open', 'CJ', 0, 0, 0, now())");
        run(jdbcUrl, "INSERT INTO order_items (order_id, menu_item_id, quantity, price, status, delay_seconds, is_locked, created_at) "
                + "VALUES (1, 1, 1, 17.00, 'pending', 15, true, now())");
        run(jdbcUrl, "INSERT INTO staff (name, role, pin_hash, is_active, created_at) "
                + "VALUES ('Morgan', 'manager', 'a-hash', true, now())");
        return jdbcUrl;
    }

    // What a database's structure is: every column with its type, whether it may be empty, and its default
    private List<String> structureOf(String jdbcUrl) throws SQLException {
        return rows(jdbcUrl, "SELECT table_name, column_name, data_type, character_maximum_length, numeric_precision, "
                + "numeric_scale, is_nullable, column_default, is_identity "
                + "FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history' "
                + "ORDER BY table_name, column_name");
    }

    // ------------------------------------------------------------------
    // 0. Which PostgreSQL these tests are running on
    // ------------------------------------------------------------------

    @Test
    void testTheDatabase_ShouldBeTheVersionTheTestsWereAskedToRunOn() throws Exception {
        // WHAT: Ask the running database what version it is, and compare with the setting
        // WHY: CI runs every test twice, on PostgreSQL 16 (the owner's laptop) and on 18 (the
        //      home server). If the image name were built wrongly, both runs would quietly be
        //      the same version and "green on 18" would mean nothing. This is also where a
        //      test run says in its output which version it was.

        // When - "16.16" or "18.7"
        String running = value(postgres.getJdbcUrl(), "SHOW server_version");
        System.out.println("The database tests are running on PostgreSQL " + running
                + " (asked for " + TestDatabase.version() + ", image " + TestDatabase.image() + ")");

        // Then - asked for "18", running "18.7"; or asked for "18.7", running exactly that.
        // The dot matters: "1" must not be satisfied by "18.7".
        String asked = TestDatabase.version();
        assertTrue(running.equals(asked) || running.startsWith(asked + "."),
                "The tests were asked to run on PostgreSQL " + asked + " but the database says it is " + running);
    }

    // ------------------------------------------------------------------
    // 1. A database from before Flyway (the owner's case)
    // ------------------------------------------------------------------

    @Test
    void testDatabaseFromBeforeFlyway_ShouldBeMarkedAtV1NotRebuilt() throws Exception {
        // WHAT: Test the first start against a database that already has tables and data
        // WHY: Running V1 here would fail ("table already exists") and the backend would not
        //      start. Flyway must record V1 as done and carry on from V2.

        // Given
        String jdbcUrl = databaseFromBeforeFlyway("before_flyway_baseline");

        // When
        migrate(jdbcUrl);

        // Then - version 1 is recorded as a baseline (not as a script that ran), and V2 ran
        assertEquals("BASELINE", value(jdbcUrl, "SELECT type FROM flyway_schema_history WHERE version = '1'"));
        assertEquals("SQL", value(jdbcUrl, "SELECT type FROM flyway_schema_history WHERE version = '2'"));
        assertEquals("t", value(jdbcUrl, "SELECT bool_and(success)::text FROM flyway_schema_history").substring(0, 1));
    }

    @Test
    void testDatabaseFromBeforeFlyway_ShouldKeepEveryRow() throws Exception {
        // WHAT: Test that nothing already in the database is lost
        // WHY: It holds the restaurant's orders and staff

        // Given
        String jdbcUrl = databaseFromBeforeFlyway("before_flyway_data");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals("2", value(jdbcUrl, "SELECT count(*) FROM tables"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM menu_items"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM orders"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM order_items"));
        assertEquals("17.00", value(jdbcUrl, "SELECT price FROM order_items"));
        assertEquals("Morgan", value(jdbcUrl, "SELECT name FROM staff"));
        assertEquals("open", value(jdbcUrl, "SELECT status FROM orders"));
    }

    @Test
    void testV2_ShouldFillInTheQuickOrderFlagAndGiveItADefault() throws Exception {
        // WHAT: Test what V2 does to tables seeded before the flag had a default
        // WHY: Those rows held NULL, which once left the Floor Map empty

        // Given - W1 has NULL, QO1 has true
        String jdbcUrl = databaseFromBeforeFlyway("before_flyway_v2");
        assertNull(value(jdbcUrl, "SELECT is_quick_order::text FROM tables WHERE table_number = 'W1'"));

        // When
        migrate(jdbcUrl);

        // Then - the NULL became false, the real Quick Order is untouched
        assertEquals("false", value(jdbcUrl, "SELECT is_quick_order::text FROM tables WHERE table_number = 'W1'"));
        assertEquals("true", value(jdbcUrl, "SELECT is_quick_order::text FROM tables WHERE table_number = 'QO1'"));

        // And a row inserted without the column (as the seed file does) now gets false
        run(jdbcUrl, "INSERT INTO tables (table_number, seat_count, status, created_at) VALUES ('W2', 2, 'available', now())");
        assertEquals("false", value(jdbcUrl, "SELECT is_quick_order::text FROM tables WHERE table_number = 'W2'"));
    }

    @Test
    void testMigrate_ASecondStart_ShouldChangeNothing() throws Exception {
        // WHAT: Test starting the backend again after the migrations have run
        // WHY: Every start runs Flyway. A file that has run must never run again.

        // Given - migrated once
        String jdbcUrl = databaseFromBeforeFlyway("before_flyway_twice");
        migrate(jdbcUrl);
        List<String> historyAfterFirstStart = rows(jdbcUrl, "SELECT version, type, checksum FROM flyway_schema_history ORDER BY installed_rank");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals(historyAfterFirstStart, rows(jdbcUrl, "SELECT version, type, checksum FROM flyway_schema_history ORDER BY installed_rank"));
        assertEquals("2", value(jdbcUrl, "SELECT count(*) FROM tables"));
    }

    // ------------------------------------------------------------------
    // 2. A brand-new database
    // ------------------------------------------------------------------

    @Test
    void testBrandNewDatabase_ShouldRunEveryMigrationFromV1() throws Exception {
        // WHAT: Test the first start against an empty database
        // WHY: A new machine, CI, and every other database test start this way

        // Given
        String jdbcUrl = newDatabase("brand_new");

        // When
        migrate(jdbcUrl);

        // Then - V1 actually ran here (type SQL, not BASELINE) and created the tables
        assertEquals("SQL", value(jdbcUrl, "SELECT type FROM flyway_schema_history WHERE version = '1'"));
        // (the twelve from V1, staff_sessions from V4, settings from V7, the two
        // notification tables from V8, and the two challenge tables from V9)
        assertEquals("18", value(jdbcUrl, "SELECT count(*) FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'"));
    }

    // ------------------------------------------------------------------
    // Both roads lead to the same place
    // ------------------------------------------------------------------

    @Test
    void testBothKindsOfDatabase_ShouldEndUpWithTheSameStructure() throws Exception {
        // WHAT: Test that a database from before Flyway and a brand-new one are identical
        //       after migrating: same tables, columns, types, and defaults
        // WHY: This is the point of adopting Flyway. Before it, two databases could quietly
        //      differ (one had a default the other lacked) and behave differently.

        // Given
        String existing = databaseFromBeforeFlyway("compare_existing");
        String brandNew = newDatabase("compare_brand_new");

        // When
        migrate(existing);
        migrate(brandNew);

        // Then
        List<String> existingStructure = structureOf(existing);
        assertFalse(existingStructure.isEmpty());
        assertEquals(existingStructure, structureOf(brandNew));
    }

    // ------------------------------------------------------------------
    // V3: one open order per table
    // ------------------------------------------------------------------

    @Test
    void testV3_ShouldMergeTwoOpenOrdersOnOneTableIntoTheOlderOne() throws Exception {
        // WHAT: Test V3 against a database where a table has two open orders
        // WHY: Older versions of the app could leave a table like that. V3 adds a database
        //      rule against it, and a rule cannot be added while rows break it: the
        //      migration would fail and the backend would not start. So V3 first folds the
        //      newer order's items into the older order, which is how the order screen has
        //      always shown such a table (all the items together, added to the first order).

        // Given - the helper gives table 1 one open order (order 1) with one item.
        //         Add a second open order on the same table with two items of its own.
        String jdbcUrl = databaseFromBeforeFlyway("v3_merge");
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, server_name, subtotal, tax, total, created_at) "
                + "VALUES (1, 'dine_in', 'open', 'Sarah', 0, 0, 0, now())");
        run(jdbcUrl, "INSERT INTO order_items (order_id, menu_item_id, quantity, price, status, delay_seconds, is_locked, created_at) "
                + "VALUES (2, 1, 1, 17.00, 'pending', 15, true, now()), (2, 1, 1, 17.00, 'draft', 15, false, now())");
        // And a closed order on the same table, which must be left alone
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, subtotal, tax, total, created_at, closed_at) "
                + "VALUES (1, 'dine_in', 'closed', 17.00, 0.51, 17.51, now(), now())");

        // When
        migrate(jdbcUrl);

        // Then - one open order is left on the table (the older one), holding all three items
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM orders WHERE table_id = 1 AND status = 'open'"));
        assertEquals("1", value(jdbcUrl, "SELECT order_id FROM orders WHERE table_id = 1 AND status = 'open'"));
        assertEquals("3", value(jdbcUrl, "SELECT count(*) FROM order_items WHERE order_id = 1"));
        assertEquals("3", value(jdbcUrl, "SELECT count(*) FROM order_items"));           // No item was lost
        // The closed order is untouched
        assertEquals("17.51", value(jdbcUrl, "SELECT total FROM orders WHERE status = 'closed'"));
    }

    @Test
    void testV3_ShouldMakeTheDatabaseRefuseASecondOpenOrderOnATable() throws Exception {
        // WHAT: Test the rule V3 adds
        // WHY: After V3 the database itself guarantees one open check per table

        // Given - table 1 has one open order (from the helper)
        String jdbcUrl = databaseFromBeforeFlyway("v3_rule");
        migrate(jdbcUrl);

        // When & Then - a second open order on table 1 is refused...
        SQLException refused = assertThrows(SQLException.class, () -> run(jdbcUrl,
                "INSERT INTO orders (table_id, order_type, status, created_at) VALUES (1, 'dine_in', 'open', now())"));
        assertTrue(refused.getMessage().contains("orders_one_open_per_table"), refused.getMessage());

        // ...but closed orders on that table, and an open order on another table, are fine
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, created_at) VALUES (1, 'dine_in', 'closed', now())");
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, created_at) VALUES (2, 'dine_in', 'open', now())");
    }

    @Test
    void testV3_ShouldGiveEveryExistingOrderVersionZero() throws Exception {
        // WHAT: Test the version column V3 adds
        // WHY: Orders that existed before need a starting version, or the first save of an
        //      old order would fail

        // Given
        String jdbcUrl = databaseFromBeforeFlyway("v3_version");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals("0", value(jdbcUrl, "SELECT version FROM orders WHERE order_id = 1"));
        assertEquals("NO", value(jdbcUrl, "SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'orders' AND column_name = 'version'"));
    }

    // ------------------------------------------------------------------
    // V4 and V5: sessions in the database, and "must change PIN"
    // ------------------------------------------------------------------

    @Test
    void testV4_ShouldCreateAnEmptySessionsTableThatAllowsOneRowPerTokenHash() throws Exception {
        // WHAT: Test the table V4 adds to a database that already has staff and orders
        // WHY: Nobody is signed in after the upgrade (sessions used to live in memory, and
        //      the backend has just restarted), so the table starts empty. Two sessions with
        //      the same token hash would make "whose request is this?" have two answers, so
        //      the database refuses the second.

        // Given
        String jdbcUrl = databaseFromBeforeFlyway("v4_sessions");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM staff_sessions"));

        String insert = "INSERT INTO staff_sessions (token_hash, staff_id, name, role, created_at, last_used_at) "
                + "VALUES ('abc123', 1, 'Morgan', 'manager', now(), now())";
        run(jdbcUrl, insert);
        SQLException refused = assertThrows(SQLException.class, () -> run(jdbcUrl, insert));
        assertTrue(refused.getMessage().contains("staff_sessions_token_hash"));

        // And - a row added without saying so does not have to change a PIN
        assertEquals("false", value(jdbcUrl, "SELECT must_change_pin::text FROM staff_sessions"));
    }

    @Test
    void testV5_ShouldMarkNobodyAndDefaultToNoChangeNeeded() throws Exception {
        // WHAT: Test the must_change_pin column V5 adds to staff
        // WHY: Existing staff must not all be told to change their PINs by the upgrade.
        //      (Whoever still holds the starter PIN is found when the backend starts, by
        //      StaffService.requireChangeOfStarterPin: SQL cannot tell, because only a hash
        //      of each PIN is stored.) The default matters for rows added with plain SQL.

        // Given - Morgan, added before the column existed
        String jdbcUrl = databaseFromBeforeFlyway("v5_must_change_pin");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals("false", value(jdbcUrl, "SELECT must_change_pin::text FROM staff WHERE name = 'Morgan'"));

        run(jdbcUrl, "INSERT INTO staff (name, role, pin_hash, is_active, created_at) VALUES ('Sarah', 'server', 'a-hash', true, now())");
        assertEquals("false", value(jdbcUrl, "SELECT must_change_pin::text FROM staff WHERE name = 'Sarah'"));
        assertEquals("NO", value(jdbcUrl, "SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'staff' AND column_name = 'must_change_pin'"));
    }

    // ------------------------------------------------------------------
    // V6: an order item's place on its order
    // ------------------------------------------------------------------

    @Test
    void testV6_ShouldGiveExistingItemsPositionZeroAndDefaultNewRowsToZero() throws Exception {
        // WHAT: Test the ring_in_position column V6 adds to order_items
        // WHY: Items that existed before the column must end up with a position (the column
        //      does not allow "no value"), and all the same one, so that the tie-break on ID
        //      lists old orders exactly as they were listed before. The default matters for
        //      rows added with plain SQL, which name only some columns.

        // Given - an order item added before the column existed
        String jdbcUrl = databaseFromBeforeFlyway("v6_ring_in_position");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals("0", value(jdbcUrl, "SELECT ring_in_position FROM order_items"));

        run(jdbcUrl, "INSERT INTO order_items (order_id, menu_item_id, quantity, price, status, delay_seconds, is_locked, created_at) "
                + "VALUES (1, 1, 1, 17.00, 'draft', 15, false, now())");
        assertEquals("0", value(jdbcUrl, "SELECT max(ring_in_position) FROM order_items"));
        assertEquals("NO", value(jdbcUrl, "SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'order_items' AND column_name = 'ring_in_position'"));
    }

    // ------------------------------------------------------------------
    // V7: the settings table
    // ------------------------------------------------------------------

    @Test
    void testV7_ShouldAddAnEmptySettingsTableToAnExistingDatabase() throws Exception {
        // WHAT: Test the settings table V7 adds
        // WHY: It must arrive EMPTY. With no row, the app uses each setting's default
        //      (for the template, the look the app has always had), so an existing
        //      restaurant's screens do not change on the day this migration runs. And a
        //      setting's name is the table's key, so there can only be one row for each.

        // Given - a database from before Flyway
        String jdbcUrl = databaseFromBeforeFlyway("v7_settings");

        // When
        migrate(jdbcUrl);

        // Then - the table is there, and empty
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM settings"));

        // And - the same name cannot be stored twice
        run(jdbcUrl, "INSERT INTO settings (setting_key, setting_value, updated_at) VALUES ('template', 'plain', now())");
        assertThrows(Exception.class, () -> run(jdbcUrl,
                "INSERT INTO settings (setting_key, setting_value, updated_at) VALUES ('template', '8-bit', now())"));
        assertEquals("plain", value(jdbcUrl, "SELECT setting_value FROM settings WHERE setting_key = 'template'"));

        // And - the time is a moment with a zone, like every table added since V4
        assertEquals("timestamp with time zone", value(jdbcUrl, "SELECT data_type FROM information_schema.columns "
                + "WHERE table_name = 'settings' AND column_name = 'updated_at'"));
    }

    // ------------------------------------------------------------------
    // V8: notifications
    // ------------------------------------------------------------------

    @Test
    void testV8_ShouldAddTwoEmptyNotificationTablesToAnExistingDatabase() throws Exception {
        // WHAT: Test the notifications and notification_dismissals tables V8 adds
        // WHY: Both must arrive EMPTY (a restaurant has no notifications until something
        //      happens), a notification must allow "for everyone" (no recipient), and a
        //      person can dismiss a notification once: the pair is the table's key.

        // Given - a database from before Flyway
        String jdbcUrl = databaseFromBeforeFlyway("v8_notifications");

        // When
        migrate(jdbcUrl);

        // Then - both tables are there, and empty
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM notifications"));
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM notification_dismissals"));

        // And - a notification for everyone, from nobody on record, can be stored; its ID is handed out
        run(jdbcUrl, "INSERT INTO notifications (kind, body, created_at) VALUES ('message', 'Fryer is down', now())");
        String id = value(jdbcUrl, "SELECT notification_id FROM notifications");
        assertNotNull(id);

        // And - one person can dismiss it once, and another person can as well
        run(jdbcUrl, "INSERT INTO notification_dismissals (notification_id, staff_id, dismissed_at) VALUES (" + id + ", 7, now())");
        assertThrows(Exception.class, () -> run(jdbcUrl,
                "INSERT INTO notification_dismissals (notification_id, staff_id, dismissed_at) VALUES (" + id + ", 7, now())"));
        run(jdbcUrl, "INSERT INTO notification_dismissals (notification_id, staff_id, dismissed_at) VALUES (" + id + ", 8, now())");
        assertEquals("2", value(jdbcUrl, "SELECT count(*) FROM notification_dismissals"));

        // And - the times are moments with a zone, like every table added since V4
        assertEquals("timestamp with time zone", value(jdbcUrl, "SELECT data_type FROM information_schema.columns "
                + "WHERE table_name = 'notifications' AND column_name = 'created_at'"));
        assertEquals("timestamp with time zone", value(jdbcUrl, "SELECT data_type FROM information_schema.columns "
                + "WHERE table_name = 'notification_dismissals' AND column_name = 'dismissed_at'"));
    }

    @Test
    void testV9_ShouldAddTwoEmptyChallengeTablesToAnExistingDatabase() throws Exception {
        // WHAT: Test the challenges and challenge_awards tables V9 adds
        // WHY: Both must arrive EMPTY (a restaurant has no challenges until a manager
        //      makes one). The database itself must refuse a challenge that ends before
        //      it starts or has no target, a second award for the same person, and the
        //      deletion of a challenge whose prize has been handed over.

        // Given - a database from before Flyway
        String jdbcUrl = databaseFromBeforeFlyway("v9_challenges");

        // When
        migrate(jdbcUrl);

        // Then - both tables are there, and empty
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM challenges"));
        assertEquals("0", value(jdbcUrl, "SELECT count(*) FROM challenge_awards"));

        // And - a challenge with only what every challenge has can be stored; its ID is handed out
        String insert = "INSERT INTO challenges (name, measure, target, starts_at, ends_at, created_by_staff_id, created_by_name, created_at) VALUES ";
        run(jdbcUrl, insert + "('Big night', 'total_sales', 500, now(), now() + interval '6 hours', 2, 'Morgan', now())");
        String id = value(jdbcUrl, "SELECT challenge_id FROM challenges");
        assertNotNull(id);

        // And - one that ends when it starts, and one with a target of nothing, are refused
        assertThrows(Exception.class, () -> run(jdbcUrl,
                insert + "('No time', 'total_sales', 500, '2026-11-18 17:00+00', '2026-11-18 17:00+00', 2, 'Morgan', now())"));
        assertThrows(Exception.class, () -> run(jdbcUrl,
                insert + "('Free prize', 'total_sales', 0, now(), now() + interval '6 hours', 2, 'Morgan', now())"));

        // And - a person can be awarded once per challenge, and another person can be as well
        String award = "INSERT INTO challenge_awards (challenge_id, staff_id, staff_name, awarded_by_staff_id, awarded_by_name, awarded_at) VALUES ";
        run(jdbcUrl, award + "(" + id + ", 7, 'Sarah', 2, 'Morgan', now())");
        assertThrows(Exception.class, () -> run(jdbcUrl, award + "(" + id + ", 7, 'Sarah', 2, 'Morgan', now())"));
        run(jdbcUrl, award + "(" + id + ", 8, 'Dan', 2, 'Morgan', now())");
        assertEquals("2", value(jdbcUrl, "SELECT count(*) FROM challenge_awards"));

        // And - an award needs a real challenge, and a challenge with an award cannot be deleted
        assertThrows(Exception.class, () -> run(jdbcUrl, award + "(987654, 7, 'Sarah', 2, 'Morgan', now())"));
        assertThrows(Exception.class, () -> run(jdbcUrl, "DELETE FROM challenges WHERE challenge_id = " + id));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM challenges"));

        // And - the times are moments with a zone, like every table added since V4
        assertEquals("timestamp with time zone", value(jdbcUrl, "SELECT data_type FROM information_schema.columns "
                + "WHERE table_name = 'challenges' AND column_name = 'ends_at'"));
        assertEquals("timestamp with time zone", value(jdbcUrl, "SELECT data_type FROM information_schema.columns "
                + "WHERE table_name = 'challenge_awards' AND column_name = 'awarded_at'"));
    }

    // ------------------------------------------------------------------
    // V10 and the seed file: the counters that hand out IDs
    // ------------------------------------------------------------------
    // PostgreSQL gives a new row its ID from a counter (a "sequence"). A row inserted WITH an
    // ID, as the seed file does in five tables, does not move the counter. The counter then
    // hands out 1, which is taken, and the insert fails with "duplicate key".

    // The five tables the seed file fills with IDs of its own: table name -> its ID column
    private static final Map<String, String> TABLES_SEEDED_WITH_IDS = new LinkedHashMap<>();
    // For each, an insert that leaves the ID to the counter, as the app does
    private static final Map<String, String> ONE_NEW_ROW = new LinkedHashMap<>();
    static {
        TABLES_SEEDED_WITH_IDS.put("prep_stations", "prep_station_id");
        TABLES_SEEDED_WITH_IDS.put("modifier_groups", "modifier_group_id");
        TABLES_SEEDED_WITH_IDS.put("modifiers", "modifier_id");
        TABLES_SEEDED_WITH_IDS.put("menu_items", "menu_item_id");
        TABLES_SEEDED_WITH_IDS.put("menu_item_modifier_groups", "menu_item_modifier_group_id");

        ONE_NEW_ROW.put("prep_stations", "INSERT INTO prep_stations (name, is_active, created_at) VALUES ('Patio', true, now())");
        ONE_NEW_ROW.put("modifier_groups", "INSERT INTO modifier_groups (name, is_required, max_selections, is_active, created_at) "
                + "VALUES ('Sauce', false, 1, true, now())");
        ONE_NEW_ROW.put("modifiers", "INSERT INTO modifiers (modifier_group_id, name, price_adjustment, is_active, created_at) "
                + "VALUES (1, 'Ketchup', 0, true, now())");
        ONE_NEW_ROW.put("menu_items", "INSERT INTO menu_items (name, price, category, is_active, created_at) "
                + "VALUES ('Soup', 8.00, 'Savory', true, now())");
        ONE_NEW_ROW.put("menu_item_modifier_groups", "INSERT INTO menu_item_modifier_groups (menu_item_id, modifier_group_id, created_at) "
                + "VALUES (1, 1, now())");
    }

    // Load the demo restaurant, the way the guide says to: the whole file, after the first start
    private void loadSeedFile(String jdbcUrl) throws SQLException, IOException {
        run(jdbcUrl, Files.readString(Path.of("peach-blossom-seed-data.sql"), StandardCharsets.UTF_8));     // Tests run in backend/
    }

    // Put the five counters back to "never used", which is how the seed file used to leave them
    private void forgetCounters(String jdbcUrl) throws SQLException {
        for (String table : TABLES_SEEDED_WITH_IDS.keySet()) {
            run(jdbcUrl, "ALTER SEQUENCE " + counterOf(jdbcUrl, table) + " RESTART WITH 1");
        }
    }

    // The name of a table's counter
    private String counterOf(String jdbcUrl, String table) throws SQLException {
        return value(jdbcUrl, "SELECT pg_get_serial_sequence('" + table + "', '" + TABLES_SEEDED_WITH_IDS.get(table) + "')");
    }

    private long highestId(String jdbcUrl, String table) throws SQLException {
        return Long.parseLong(value(jdbcUrl, "SELECT coalesce(max(" + TABLES_SEEDED_WITH_IDS.get(table) + "), 0) FROM " + table));
    }

    // Add one row to each of the five tables. Returns what happened to each, so that one
    // failure does not hide the other four: the new row's ID, or the database's refusal.
    private Map<String, String> addOneRowToEach(String jdbcUrl) throws SQLException {
        Map<String, String> outcome = new LinkedHashMap<>();
        for (String table : TABLES_SEEDED_WITH_IDS.keySet()) {
            try {
                run(jdbcUrl, ONE_NEW_ROW.get(table));
                outcome.put(table, String.valueOf(highestId(jdbcUrl, table)));
            } catch (SQLException refused) {
                outcome.put(table, refused.getMessage().lines().findFirst().orElse("refused"));
            }
        }
        return outcome;
    }

    @Test
    void testSeedFile_ANewRowInEachTableItFills_ShouldGetTheNextFreeId() throws Exception {
        // WHAT: Load the demo data into a new database, then add a row to each of the five tables
        // WHY: On a new database the migrations run before the seed file is loaded, so V10 finds
        //      nothing to fix. The seed file has to leave the counters right by itself.

        // Given
        String jdbcUrl = newDatabase("seeded_new");
        migrate(jdbcUrl);
        loadSeedFile(jdbcUrl);

        // When & Then - one past the highest ID the file wrote
        assertEquals(Map.of("prep_stations", "3", "modifier_groups", "9", "modifiers", "34",
                "menu_items", "53", "menu_item_modifier_groups", "15"), addOneRowToEach(jdbcUrl));
    }

    @Test
    void testV10_ADatabaseThatAlreadyHoldsTheDemoData_ShouldHaveItsCountersMoved() throws Exception {
        // WHAT: Update a database that was seeded by the old file (the owner's laptop and server)
        // WHY: The file is never loaded there again, so only a migration can put it right

        // Given - the last version before V10, with the demo data and counters that never moved
        String jdbcUrl = newDatabase("seeded_before_v10");
        migrateOnlyTo(jdbcUrl, "9");
        loadSeedFile(jdbcUrl);
        forgetCounters(jdbcUrl);

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals(Map.of("prep_stations", "3", "modifier_groups", "9", "modifiers", "34",
                "menu_items", "53", "menu_item_modifier_groups", "15"), addOneRowToEach(jdbcUrl));
    }

    @Test
    void testV10_AnEmptyDatabase_ShouldStillStartAtOne() throws Exception {
        // WHAT: V10 on a database with no rows, which is every new one
        // WHY: "One past the highest ID" has no answer in an empty table

        // Given
        String jdbcUrl = newDatabase("empty_v10");

        // When
        migrate(jdbcUrl);

        // Then
        assertEquals(Map.of("prep_stations", "1", "modifier_groups", "1", "modifiers", "1",
                "menu_items", "1", "menu_item_modifier_groups", "1"), addOneRowToEach(jdbcUrl));
    }

    @Test
    void testV10_ACounterThatIsAlreadyAhead_ShouldNotMoveBack() throws Exception {
        // WHAT: V10 on a database whose counters are past the highest ID
        // WHY: That is normal: rows were added and later deleted. Moving back would hand out an ID
        //      a deleted row once had, and an old order could then point at the wrong menu item.

        // Given - the demo data, and counters that have handed out 500
        String jdbcUrl = newDatabase("ahead_v10");
        migrateOnlyTo(jdbcUrl, "9");
        loadSeedFile(jdbcUrl);
        for (String table : TABLES_SEEDED_WITH_IDS.keySet()) {
            run(jdbcUrl, "SELECT setval('" + counterOf(jdbcUrl, table) + "', 500)");
        }

        // When
        migrate(jdbcUrl);

        // Then - 501 is next, as it would have been without V10
        assertEquals(Map.of("prep_stations", "501", "modifier_groups", "501", "modifiers", "501",
                "menu_items", "501", "menu_item_modifier_groups", "501"), addOneRowToEach(jdbcUrl));
    }

    // ------------------------------------------------------------------
    // V11: indexes for the queries that run all day
    // ------------------------------------------------------------------
    // An index is a sorted list the database keeps beside a table, so that it can go
    // straight to the rows with a given value ("the items of order 812") where it would
    // otherwise read the whole table to find them. Hibernate only checks columns
    // (ddl-auto=validate) and would not notice an index that was missing, renamed, or on
    // the wrong columns; these tests are what notices.

    // The five indexes V11 adds: each one's name, and how the database itself describes it.
    // "btree" is PostgreSQL's ordinary kind of index. None of them has a WHERE (which would
    // make it a "partial" index, holding only some rows): see the migration for why the
    // edit-window one in particular must not.
    private static final Map<String, String> V11_INDEXES = new LinkedHashMap<>();
    static {
        V11_INDEXES.put("order_items_order_id",
                "CREATE INDEX order_items_order_id ON public.order_items USING btree (order_id)");
        V11_INDEXES.put("order_items_is_locked_delay_expires_at",
                "CREATE INDEX order_items_is_locked_delay_expires_at ON public.order_items USING btree (is_locked, delay_expires_at)");
        V11_INDEXES.put("payments_order_id",
                "CREATE INDEX payments_order_id ON public.payments USING btree (order_id)");
        V11_INDEXES.put("order_item_modifiers_order_item_id",
                "CREATE INDEX order_item_modifiers_order_item_id ON public.order_item_modifiers USING btree (order_item_id)");
        V11_INDEXES.put("orders_status_closed_at",
                "CREATE INDEX orders_status_closed_at ON public.orders USING btree (status, closed_at)");
    }

    // Every index in the database: its name -> how the database describes it. (pg_indexes
    // is PostgreSQL's own list. Flyway's bookkeeping table is left out.)
    private Map<String, String> indexesOf(String jdbcUrl) throws SQLException {
        Map<String, String> indexes = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "test", "test");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT indexname, indexdef FROM pg_indexes "
                     + "WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history' ORDER BY indexname")) {
            while (result.next()) {
                indexes.put(result.getString(1), result.getString(2));
            }
        }
        return indexes;
    }

    private void assertHasTheV11Indexes(String jdbcUrl) throws SQLException {
        Map<String, String> indexes = indexesOf(jdbcUrl);
        for (Map.Entry<String, String> expected : V11_INDEXES.entrySet()) {
            assertEquals(expected.getValue(), indexes.get(expected.getKey()), "index " + expected.getKey());
        }
    }

    @Test
    void testV11_ABrandNewDatabase_ShouldHaveTheFiveIndexes() throws Exception {
        // WHAT: Test that the five indexes exist after the migrations run, on exactly the
        //       columns the queries filter by, in that order
        // WHY: Without them, finding one order's items means reading every item the
        //      restaurant has ever sold, and the task that locks expired items does that
        //      once a second for as long as the backend is up.

        // Given
        String jdbcUrl = newDatabase("v11_brand_new");

        // When
        migrate(jdbcUrl);

        // Then
        assertHasTheV11Indexes(jdbcUrl);
    }

    @Test
    void testV11_ADatabaseThatAlreadyHoldsChecks_ShouldGetTheIndexesAndKeepEveryRow() throws Exception {
        // WHAT: Test V11 against a database as the previous release left it, with a paid
        //       check in it: the owner's laptop and the home server
        // WHY: An index is built from the rows already there. It must come out right on a
        //      table with data, and adding it must not change a single row.

        // Given - a database at V10, holding one paid check: two items, a modifier, a payment
        String jdbcUrl = newDatabase("v11_with_checks");
        migrateOnlyTo(jdbcUrl, "10");
        run(jdbcUrl, "INSERT INTO tables (table_number, seat_count, status, created_at) VALUES ('W1', 2, 'available', now())");
        run(jdbcUrl, "INSERT INTO menu_items (name, price, category, is_active, created_at) VALUES ('Chicken Cutty', 17.00, 'Savory', true, now())");
        run(jdbcUrl, "INSERT INTO orders (table_id, order_type, status, server_name, subtotal, tax, total, created_at, closed_at) "
                + "VALUES (1, 'dine_in', 'closed', 'CJ', 34.00, 1.02, 35.02, now() - interval '1 hour', now())");
        run(jdbcUrl, "INSERT INTO order_items (order_id, menu_item_id, quantity, price, status, delay_seconds, is_locked, delay_expires_at, created_at) "
                + "VALUES (1, 1, 1, 17.00, 'completed', 15, true, now() - interval '50 minutes', now()), "
                + "(1, 1, 1, 17.00, 'completed', 15, true, now() - interval '50 minutes', now())");
        run(jdbcUrl, "INSERT INTO order_item_modifiers (order_item_id, modifier_id, price_adjustment, created_at) VALUES (1, 8, 0, now())");
        run(jdbcUrl, "INSERT INTO payments (order_id, amount, tip_amount, payment_method, status, created_at) "
                + "VALUES (1, 35.02, 6.00, 'cash', 'completed', now())");
        String rowsBefore = String.join(",", rowCounts(jdbcUrl));
        assertNull(indexesOf(jdbcUrl).get("order_items_order_id"), "the database at V10 should not have the index yet");

        // When
        migrate(jdbcUrl);

        // Then - the indexes are there, and so is every row
        assertHasTheV11Indexes(jdbcUrl);
        assertEquals(rowsBefore, String.join(",", rowCounts(jdbcUrl)));
        assertEquals("2|1|1|1|", rowsBefore.replace(",", "|") + "|");
        // And a row can still be found through each new index's column
        assertEquals("2", value(jdbcUrl, "SELECT count(*) FROM order_items WHERE order_id = 1"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM payments WHERE order_id = 1"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM order_item_modifiers WHERE order_item_id = 1"));
        assertEquals("1", value(jdbcUrl, "SELECT count(*) FROM orders WHERE status = 'closed' AND closed_at <= now()"));
    }

    // How many rows the four tables V11 indexes hold: items, modifiers, payments, orders
    private List<String> rowCounts(String jdbcUrl) throws SQLException {
        List<String> counts = new ArrayList<>();
        for (String table : List.of("order_items", "order_item_modifiers", "payments", "orders")) {
            counts.add(value(jdbcUrl, "SELECT count(*) FROM " + table));
        }
        return counts;
    }

    @Test
    void testV11_BothKindsOfDatabase_ShouldEndUpWithTheSameIndexes() throws Exception {
        // WHAT: Test that a database from before Flyway and a brand-new one hold exactly the
        //       same indexes after migrating, the five from V11 among them
        // WHY: testBothKindsOfDatabase_ShouldEndUpWithTheSameStructure compares columns and
        //      cannot see an index. Two databases that differ in an index give the same
        //      answers at very different speeds, which is the hardest kind of difference
        //      to notice.

        // Given
        String existing = databaseFromBeforeFlyway("v11_compare_existing");
        String brandNew = newDatabase("v11_compare_brand_new");

        // When
        migrate(existing);
        migrate(brandNew);

        // Then
        assertHasTheV11Indexes(existing);
        assertEquals(indexesOf(brandNew), indexesOf(existing));
    }

    @Test
    void testV11_TheEditWindowQuery_ShouldGoThroughItsIndexOnceTheTableHasGrown() throws Exception {
        // WHAT: Fill order_items with 20,000 rows, of which five are still in their edit
        //       window, and ask the database HOW it would run the query that looks for
        //       expired, unlocked items
        // WHY: That query (OrderItemRepository.findExpiredUnlockedItems) runs once a second
        //      for as long as the backend is up, and nearly every row it passes over is a
        //      locked item from a check paid long ago. An index that exists but is not the
        //      one this query can use would pass the tests above and change nothing.
        //
        // EXPLAIN makes PostgreSQL answer with its plan for a query in place of the rows:
        // "Seq Scan" means it reads the whole table, "Index Scan" or "Bitmap Index Scan"
        // that it goes through an index, which it names.

        // Given - 20,000 locked items whose windows closed long ago, and five still open.
        // generate_series(1, 20000) is the numbers 1 to 20000, one row each.
        String jdbcUrl = newDatabase("v11_edit_window");
        migrate(jdbcUrl);
        String insert = "INSERT INTO order_items (order_id, menu_item_id, quantity, price, status, delay_seconds, is_locked, delay_expires_at, created_at) ";
        run(jdbcUrl, insert + "SELECT n / 5 + 1, 1, 1, 10.00, 'completed', 15, true, now() - interval '1 day' - n * interval '1 minute', now() "
                + "FROM generate_series(1, 20000) AS n");
        run(jdbcUrl, insert + "SELECT 5000 + n, 1, 1, 10.00, 'limbo', 15, false, now() + interval '10 seconds', now() "
                + "FROM generate_series(1, 5) AS n");
        // ANALYZE makes the database count what is in the table. Its plans are chosen from
        // those counts, and it has not had time to take them by itself.
        run(jdbcUrl, "ANALYZE order_items");

        // When - the query as Hibernate writes it, with the values the scheduled task passes
        String plan = String.join("\n", rows(jdbcUrl, "EXPLAIN SELECT * FROM order_items "
                + "WHERE delay_expires_at <= now() AND is_locked = false"));

        // Then
        assertTrue(plan.contains("order_items_is_locked_delay_expires_at"), "the plan does not use the index:\n" + plan);
        assertFalse(plan.contains("Seq Scan"), "the plan still reads the whole table:\n" + plan);

        // And the same for one check's items, the lookup behind opening, sending, and paying
        String itemsOfOneCheck = String.join("\n", rows(jdbcUrl, "EXPLAIN SELECT * FROM order_items "
                + "WHERE order_id = 812 ORDER BY ring_in_position, order_item_id"));
        assertTrue(itemsOfOneCheck.contains("order_items_order_id"), "the plan does not use the index:\n" + itemsOfOneCheck);
        assertFalse(itemsOfOneCheck.contains("Seq Scan"), "the plan still reads the whole table:\n" + itemsOfOneCheck);
    }
}
