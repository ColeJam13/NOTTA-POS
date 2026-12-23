-- V11: indexes for the queries that run all day.
--
-- WHAT AN INDEX IS: a sorted list the database keeps beside a table, like the index
-- at the back of a book. Asked for "the items of order 812", the database looks 812
-- up in the list and goes straight to those rows. With no index it reads the whole
-- table, every time, to find them (a "sequential scan").
--
-- WHY NOW: order_items, payments, and order_item_modifiers had no index but their own
-- ID, and orders had none on when a check was closed. Yet nearly every screen finds
-- rows by another column, and one query does so once a second for as long as the
-- backend is up. On a new database nobody could tell: the tables are a few rows long.
-- But these tables only ever grow (a paid check is never removed), so every one of
-- these queries got a little slower with every order taken. With one made-up year in
-- the database (54,750 checks, 273,750 items) each took 3 to 12 milliseconds on the
-- machine this was written on, and with its index each takes under half a
-- millisecond. (Measured on PostgreSQL 16 and 18; the pull request has the numbers.)
--
-- WHAT IT COSTS: disk space (12 MB for that year, all five together, beside 75 MB of
-- data) and a little work on each insert, because the database keeps every list in
-- order as rows are added. Nothing about the data changes: no row is touched, and
-- every query gives the answer it gave before.
--
-- Building an index stops rows being ADDED to that table until it is done (reading
-- still works). That does not matter here: Flyway runs this at start-up, before the
-- backend answers anyone, and on the year above all five took a fifth of a second.
--
-- NAMES: <table>_<columns>, like the indexes in V4, V8, and V9.

-- The items of one check, or of many checks at once. Opening a table, sending,
-- paying, the kitchen display, and the Tables screen all start here:
--   OrderItemRepository.findByOrderId, findByOrderIdIn, findByOrderIdAndStatus, and
--   the three "items sold" counts behind the leaderboard and challenges.
CREATE INDEX order_items_order_id ON order_items (order_id);

-- Items whose edit window has run out and are not locked yet:
--   OrderItemRepository.findExpiredUnlockedItems, which TimerScheduledTask runs
--   EVERY SECOND. Nearly every row in the table is a locked item from a check paid
--   long ago, and the task wants the handful that are not.
--
-- Two columns, is_locked first: the list is sorted by is_locked and, within that, by
-- the time the window closes. The few unlocked items sit together at one end, soonest
-- first, so "unlocked and expired by now" is one short stretch of the list.
--
-- NOT a "partial" index. A partial index holds only some of the rows; here that would
-- be  CREATE INDEX ... ON order_items (delay_expires_at) WHERE is_locked = false,
-- which would be tiny (16 kB against 3.6 MB for the year above). But the database may
-- only use a partial index when it can PROVE the query asks for nothing outside it,
-- and this query does not say "false": it says "is_locked = ?" with the value passed
-- in beside it (a parameter). PostgreSQL has two ways to plan such a query:
--   - afresh each time, with the values known (a "custom plan"). It then sees "false"
--     and can use a partial index. This is what it chose for this query every time
--     it was watched, on 16 and on 18.
--   - once, for every possible value (a "generic plan"). It cannot know the value
--     will be false, cannot use the partial index, and reads the whole table.
-- Which of the two it uses is PostgreSQL's own choice, and a server setting
-- (plan_cache_mode) can force the second. A query that runs every second should not
-- depend on that choice. The ordinary index below is used either way.
CREATE INDEX order_items_is_locked_delay_expires_at ON order_items (is_locked, delay_expires_at);

-- The payments of one check, or of the 50 closed checks the Tables and Quick Orders
-- screens list (asked again every 3 seconds per open screen):
--   PaymentRepository.findByOrderId and findByOrderIdIn.
CREATE INDEX payments_order_id ON payments (order_id);

-- The modifiers of one item, or of every item on the open checks:
--   OrderItemModifierRepository.findByOrderItemId, findByOrderItemIdIn, and the
--   delete that runs when an item's modifiers are replaced.
CREATE INDEX order_item_modifiers_order_item_id ON order_item_modifiers (order_item_id);

-- Closed checks by when they were closed: one day's or one month's for Financials,
-- the leaderboard, and challenges (OrderRepository.findByStatusAndClosedAtBetween),
-- the 50 most recent for the Tables screen, and the search box's closed checks.
-- Status first, then the time: all the closed checks sit together, in the order they
-- were closed, so both "closed between these two moments" and "the latest closed"
-- are one stretch of the list. It also finds the open checks (status alone), which
-- are few.
CREATE INDEX orders_status_closed_at ON orders (status, closed_at);
