# NOTTA-POS: fixes and tuning for pandorasbox (work order, revision 2)

Revision 2, written 2026-12-22 against `main` at `4c61fa3` (the merge of #305). It replaces revision 1 of 2026-12-21. Read `CLAUDE.md` first; its working rules and conventions apply to every step here.

## What changed in this revision

Revision 1 had five steps, S0 to S4. S0 and S1 are merged, and both were checked afterwards (see "Done and checked"). Nothing in them needs changing. The same check went over what was done on the server by hand and what was planned in chat, and found work that revision 1 does not cover:

- **A new first step, S1a.** One frontend test passes or fails depending on the millisecond it starts in, and it has already failed once on `main`. And the server runs PostgreSQL 18, which no automatic test uses.
- **S2 is unchanged.** Its claims were measured again on PostgreSQL 18.7, the server's version, and hold.
- **S3 grows.** A start-and-stop script exists only on the server and belongs in the repository beside the service file. The guide gains the firewall rule and a way back if the new service file does not start.
- **S4 has two corrections:** how the list of trusted proxies is written, and a warning for the later move to Spring Boot 4.2.
- **Three new steps after S4.** S5 picks up the clean-up order that was written in chat and never reached the repository. S6 is what a real phone showed. S7 is the demo link, which is what the server is for. S6 and S7 wait for the owner.

## Before you start

- **You work in the repository only.** The owner runs every command on the server himself. Do not connect to it, and do not ask for a password or a settings file from it.
- **Put this file in place first.** In the first pull request under this revision, replace `Documentation/pandorasbox-brief.md` with this text, and bring "Current state" in `CLAUDE.md` into line with the order below (S1a is next).
- **Check the facts below against the current files** before each step. If one is wrong, say so in the pull request.
- **Do not look for `v1-cleanup-brief.md`.** It was written in chat on 2026-12-10 (steps C1 to C3) and is not in the repository. S1 took three of its items; S5 below takes the rest.

## The server this is for

| | |
|---|---|
| Machine | Ubuntu Server 26.04, Intel i5-12500 (6 cores, 12 threads), 16 GB memory. Server clock on UTC |
| App | `/mnt/staging/notta/app`: the jar, `application-local.properties`, `VERSION.txt`, the demo data. Runs as the Linux account `notta`, which cannot log in |
| Service | `/etc/systemd/system/notta.service`. Starts at boot, restarts 10 seconds after a crash, needs `/mnt/staging` mounted |
| Java | 21, started with `-Xmx512m -Duser.timezone=America/New_York` |
| Database | PostgreSQL 18.7, service `postgresql@18-main`, database `notta_pos`, data in `/mnt/staging/notta/postgres-18`, reachable only from the machine itself |
| Firewall | `ufw`. Port 8080 is open to the home network's address range and to nothing else |
| Measured | 446 MB of memory about 3 minutes after the first start; starts in 3.9 seconds |
| Shares with | A large file archive that keeps the staging drive and the internet connection busy for hours at a time |
| Reached from | The home network on port 8080. Later, a Cloudflare tunnel |
| Running now | The build of #303 (`237e492`), as far as this brief knows. It has neither S0 nor S1 until the owner updates it |
| Only on the server | The service file; `notta.sh` in the owner's home folder (start, stop, restart, status; written in chat on 2026-12-21 and run on the server); a PIN reset that was pasted once as SQL |

It holds made-up data only. It is a test host, not a live restaurant. There is still no backup.

## Done and checked

| Step | Pull request | What it did |
|---|---|---|
| S0 | #304 | Choosing a new PIN asks for one thing at a time. Straight after sign-in it takes two entries; after a page reload, three, with the current PIN asked for first and by name. Home says once that the new PIN is set |
| S1 | #305 | The demo data moves its five ID counters (the seed file for new databases, migration `V10` for old ones). Queries are no longer logged by default. Text is sent compressed. `robots.txt` refuses search engines |

Checked on 2026-12-22, after both were merged:

- CI is green on `4c61fa3`: the backend tests, the frontend lint, build and tests, and the packaged jar.
- Run again outside CI: lint, all 460 frontend tests, and the build. All clean.
- `V10` and the seed file's new block were run by hand on PostgreSQL 18.7 in four situations: a new database; a database seeded by the old file, which is the server's case (adding a menu item failed with "duplicate key" before `V10` and got ID 53 after it); an empty database; and counters already at 500. All four came out right.
- Both pull requests were read against every point revision 1 asked for. All are met. One thing S1 found on its own is worth knowing: the old `BasicBinder` logging line had done nothing since Hibernate 6, and the example file now names the logger that works.

One line of S0's "done when" is still open, and it is the owner's: he has not yet done it himself on a phone. See "For the owner".

## Order of work

One pull request per step, in this order, each branched from an up-to-date `main` and merged by the owner before the next begins (working rules 1 and 10).

| Order | Step | What | Size | Waits for |
|---|---|---|---|---|
| 1 | S1a | Tests that depend on the clock, and PostgreSQL 18 in CI | Small | Nothing |
| 2 | S2 | Database indexes | Small | Nothing |
| 3 | S3 | Linux service, scripts, backup and guide | Medium | The owner: two pasted files and one decision |
| 4 | S4 | Ready for a tunnel | Medium | Nothing |
| 5 | S5 | Clean-up left from the version 1 sweep | Small | The owner: two yes-or-no answers. The rest can start without them |
| 6 | S6 | What a real phone showed | Not known yet | The owner: screenshots |
| 7 | S7 | A demo copy for the link | A proposal first | The owner: a go-ahead |

If a step is waiting for the owner, say so and go on to the next one that is not.

U2 from `phase-2-plan.md` (Node 24 in CI and the frontend tool bumps) still fits in any gap. When it is done, also move `actions/checkout` and `actions/setup-node` to their current major versions. GitHub's runs now carry a warning that version 4 of each was built for Node 20, which is past its end.

## S1a. Tests that depend on the clock, and PostgreSQL 18 in CI

### A test that fails by the clock

On 2026-11-22 the CI run for the merge of #302 failed on `main`. The same code had passed minutes before on its pull request, and passed again on the next run. A test that does this is called flaky: it fails now and then with no change to the code, and teaches everyone to ignore a red mark.

The test is in `Challenges.challenges.test.jsx`: "a challenge set for later is listed as coming up, with when it starts and no progress yet". It expected "Starts in 1d 2h" and the screen said "Starts in 1d 1h".

Why: the test sets the start to now plus 26 hours plus one second. `asBackendStamp` (in `services/serverClock.js`) drops the milliseconds, so up to 999 of that spare second are gone at once. What is left is between a millisecond and a second, and the test then waits for a request and a drawing of the screen. When that takes longer than what is left, the gap is under 26 hours and the screen rounds down.

Three places in `challengeRules.test.js` build their times the same way ("plus 1000"). They read the time straight away, so they fail far less often, but the fault is the same.

**The fix:**

1. **Show it failing on purpose first** (rule 13). Make the test's fake backend answer a second and a half late, watch it fail with the same message as above, and say so in the pull request.
2. **Keep every such time well clear of the edge.** A time the test reads in hours sits half an hour inside (26 hours 30 minutes, not 26 hours 1 second); one read in minutes sits half a minute inside. Where a function can be handed a fixed "now", do that instead: then there is no clock in the test at all.
3. **Look through every test file** for a time built from the current moment and then read back to the minute or the hour. List what was found, fixed or not, in the pull request.

### PostgreSQL 18 in CI

The server runs PostgreSQL 18.7. The owner's laptop, every backend test and the packaged-jar check run 16. The migrations and the seed file were run by hand on 18.7 on 2026-12-22 and work, but nothing repeats that when the next migration is written.

- The image name `postgres:16-alpine` is written in three test classes (`BaseRepositoryTest`, `BaseIntegrationTest`, `DatabaseMigrationTest`) and once in `ci.yml`, for the packaged-jar job. Give the tests one place that names it, read from a setting, with 16 as the value when nothing is set.
- Have CI run on both 16 and 18. GitHub calls this a matrix: one job description, run once per value. At the least, `DatabaseMigrationTest` and the packaged-jar job (which starts the real jar and runs `deploy/smoke-test.sh`) must run on both. If running the whole backend job twice keeps CI under about four minutes, do that; it is simpler than picking tests.
- If anything fails on 18, stop and report it before changing anything else. The server is running that combination today.

### While in `CLAUDE.md`

- The versions table says the owner's machine and the tests both run PostgreSQL 16. Add the server (18.7) and 18's end-of-support date, read from endoflife.date. The other dates in that table were read on 2026-11-21; read them again (rule 17).
- The heading "Current state (November 2026)" and "everything through pull request #304" are both behind.

**Done when:** no test named above sits within a second of an edge, the sweep is reported, and CI shows the migration tests and the packaged jar green on both 16 and 18.

## S2. Database indexes

An index lets the database go straight to the matching rows. Without one it reads the whole table each time. `order_items`, `payments` and `order_item_modifiers` have no index except their own ID, and `orders` has none on `closed_at`, yet the most frequent queries look rows up by other columns.

Measured on a throwaway PostgreSQL 16 holding one made-up year (150 checks a day: 54,750 orders, 273,750 items). Middle of nine runs, in milliseconds. This was not the owner's server, so compare the ratio, not the exact times.

| Query | How often | Now | With an index |
|---|---|---|---|
| Expired edit windows (`findExpiredUnlockedItems`) | Every second, always | 18.8 | 0.01 |
| Items for 20 open checks | Every 3 seconds per open screen | 27.6 | 0.05 |
| Items for one check | Opening, sending, paying | 24.4 | 0.02 |
| Payments for 50 checks | Every 3 seconds per Tables screen | 6.8 | 0.05 |
| Modifiers for 100 items | Every 3 seconds per open screen | 12.2 | 0.08 |
| One day's closed checks | Financials, leaderboard | 22.4 | 0.05 |
| 50 latest closed checks | Every 3 seconds per Tables screen | 41.5 | 0.08 |

Measured again on 2026-12-22 on PostgreSQL 18.7, the server's version, with the same made-up year: the edit-window query took 33.7 ms without an index and 0.06 ms with one, and the other indexes tried were used the same way. The conclusion stands.

On today's nearly empty database nobody will notice a difference. The cost of waiting grows with every order kept. All five indexes together took 9 MB for that year.

**Build:** one migration, `V11`, with these five:

- `order_items (order_id)`
- `order_items (is_locked, delay_expires_at)`
- `payments (order_id)`
- `order_item_modifiers (order_item_id)`
- `orders (status, closed_at)`

Use an ordinary two-column index for the edit-window query, not a partial one (`WHERE is_locked = false`). The query passes `is_locked` as a parameter, and PostgreSQL cannot match a parameter to a partial index when it plans the query once for all values. This was tried on 18.7: with a partial index the database still read the whole table; with the two-column index it did not.

**Done when:** a test confirms the five indexes exist after the migrations run, and the pull request shows `EXPLAIN` output for the first query using its index on a database with enough rows for the choice to matter.

## S3. Linux service, scripts, backup and guide

**Needs from the owner first,** pasted to you:

1. The output of `systemctl cat notta`. The working service file exists only on the server. It holds no password.
2. The output of `cat ~/notta.sh`, his start-and-stop script.
3. His decision on where backups go (see "For the owner").

Start from his two files; do not write new ones from scratch. If he has not pasted them, ask once and go on to S4.

Add a `deploy/linux` folder and have `package.sh` copy it into the package, as it does for `deploy/windows`. Linux scripts must keep Linux line endings: `package.sh` converts the Windows files only, and `.gitattributes` pins line endings for `*.cmd` only today. Add a line there that pins everything in `deploy/linux` to Linux endings, so a checkout on Windows cannot break them.

### The service file

Keep what works: the account, the memory cap, the time zone, the restart rule and the requirement that staging is mounted. That last one matters. If the drive is missing, `/mnt/staging` is an empty folder on the system drive, and anything written there lands in the wrong place.

Add:

- **Start after PostgreSQL.** The app stops at start-up if the database is not answering. Name the real database service, `postgresql@18-main`. On Ubuntu, plain `postgresql` is a wrapper that reports "started" before the database itself is up. The version is part of that name, so say in the guide where to change it.
- **`-XX:+ExitOnOutOfMemoryError`.** Without it, a Java program that runs out of memory can limp on half-working. With it, the program stops and the service restarts it clean.
- **Limits on what it can touch:** no new privileges, a read-only view of the system, its own temporary folder, no view of home folders, and the archive drives and `/mnt/pandora` hidden. systemd has a setting for each. Comment every line with what it prevents. First find out what the app writes while running (it should be nothing outside its temporary folder) and say so in the pull request, because a read-only rule that is one folder too strict stops the app from starting.
- **A way back.** The guide tells the owner to keep a copy of his current service file before replacing it, how to read why the new one did not start (`journalctl -u notta`), and how to put the copy back.

### The start-and-stop script

`notta.sh` goes into `deploy/linux` as the owner has it: `start` brings the database up first and waits until the page answers, `stop` takes the app down first, and `status` changes nothing. Put the two service names in variables at the top, and pass it through `shellcheck`. It has run on the real server; say so in the guide.

### Backups

A script and a daily systemd timer. There is no backup today, and the database sits on a drive that also carries heavy archive traffic.

- **Run it as the `postgres` account** over the local socket. PostgreSQL trusts that account by its Linux identity, so no password is stored in the script.
- **Write to a different drive from the database.** Proposed: `/var/backups/notta` on the system drive, keeping the newest 14. **This is the owner's decision.**
- Write to a temporary name and rename on success, so a failed backup never looks like a good one. Delete old copies only after a new one succeeds.
- The files hold staff PIN hashes. The owner's login may read them, so he can copy them to his laptop. Other accounts may not.
- **Prove a restore:** back up, restore into a second empty database, compare row counts. A backup nobody has restored is a guess.

### A way back in

A manager who forgets their PIN has no way in if no other manager can sign in. This happened to the owner on 2026-12-21. Add a script, `set-manager-pin.sh`, run on the server by someone with `sudo`:

- It asks for the new PIN twice without showing it, and never puts it in a command line or a log.
- It applies the app's own rules: four digits, not 1234, not in use by another active person.
- If there is more than one active manager, it lists them by name and asks which.
- It signs that person out everywhere.

The owner was given a hand-pasted version of this on 2026-12-21, tested on PostgreSQL 16. It borrows PostgreSQL's `pgcrypto` extension inside one transaction and removes it again, so nothing is left in the database.

### The guide

`Documentation/linux-host.md`, in the style of `test-host.md`: first install, opening port 8080 to the home network only (the `ufw` rule, with the address range as something to fill in), choosing the first PIN before the port is opened, updating (back up first, every time; migrations run by themselves at the next start), restoring, reading the log, and undoing an update. Say near the top which parts have run on the real server and which have not.

**Done when:** the service file passes `systemd-analyze verify`, the scripts pass `shellcheck`, the restore is proven, and the package contains the Linux files.

## S4. Ready for a tunnel

Later the app will sit behind Cloudflare Tunnel. A small program on the server, `cloudflared`, receives requests from Cloudflare and passes them to `http://localhost:8080`. Seen from the backend, every visitor then comes from the machine itself, over plain HTTP.

Two problems are expected. Both come from reading the code and **neither has been seen happening**, so prove each one first:

1. **Sign-in is refused.** The browser sends `Origin: https://...` and the backend sees `http`. Spring compares the two, decides the request is from another site, and checks it against `notta.cors.allowed-origins`, which does not list it.
2. **The wrong-PIN pause hits everyone.** `SignInGuard` counts per address (`StaffController` hands it `request.getRemoteAddr()`), and every visitor has the same one.

The expected fix is settings only:

| Setting | Value |
|---|---|
| `server.forward-headers-strategy` | `native` |
| `server.tomcat.remoteip.internal-proxies` | `127.0.0.0/8,::1/128` |
| `server.tomcat.remoteip.remote-ip-header` | `CF-Connecting-IP` |

The second one is a security setting. Its default also trusts `192.168.0.0/16`, so any device on the home Wi-Fi could send a made-up address with each guess and never be paused.

**Two corrections to revision 1:**

- **How the second value is written.** Tomcat 11 reads this setting either as a list of address ranges separated by commas (the form above) or as one regular expression. Older Tomcat took a regular expression only. Write the list with no spaces, and let check 4 below prove that the Tomcat inside this Spring Boot reads it as meant. If it does not, write the same two ranges as one regular expression, and remember that a backslash in a `.properties` file is written twice.
- **Spring Boot 4.2 reorganises these settings.** From 4.2 the first setting gives way to ones under `server.request.header.forwarded`, and some defaults change. The project is on 4.1.3, so the names above are right today. Record it in the notes of the Spring Boot row of the versions table: the move to 4.2 must rename the settings (the release notes have the exact names) and run this step's checks again. A settings file on a server that keeps the old names would stop reading the proxy's headers without any error.

**Build:**

- Add the three as commented lines in `application-local.properties.example`, with a plain explanation. They stay off by default.
- Extend `deploy/smoke-test.sh` to run the real jar both ways, with a public-looking host name, `X-Forwarded-Proto: https` and `CF-Connecting-IP`:
  1. Settings off: sign-in is refused. If it is not, this brief is wrong; say so and stop.
  2. Settings on: the same sign-in works.
  3. Settings on: five wrong PINs from one visitor address pause that address, and a second visitor address is not paused.
  4. Settings on: a request arriving at the machine's own network address, not `localhost`, with a made-up `CF-Connecting-IP`, is counted under its real address.
- Update rule 5 in `test-host.md`, the matching part of `linux-host.md`, and the known gap in `CLAUDE.md` about proxies.

Installing `cloudflared`, choosing who may visit, and starting the tunnel are the owner's, and are not part of this step. This does not settle D8, which is about HTTPS inside a restaurant.

## S5. Clean-up left from the version 1 sweep

A sweep of the whole app on 2026-12-10 produced a clean-up order that stayed in chat. Each item below was checked against `main` on 2026-12-22 and is still true.

**Can start now:**

- **Leftover `console.log` lines.** There are 18, in `views/CreateOrder/CreateOrder.jsx` and `views/CreateOrder/orderActions.js`. They write what a server rings in to the browser's console on every device. Remove them; keep `console.error` where a failure is reported. Add the lint rule that refuses `console.log` and still allows `console.error` and `console.warn`, so they do not come back.
- **The logo is 1.4 MB.** `src/assets/NOTTA LOGO.png` is sent to every device once, and it is the largest thing the app sends by far: the script is 315 kB and the stylesheet 171 kB before compression. Compression does not help, because a picture is already compressed. `public/logo512.png` is 384 kB. The logo is 1264 pixels wide and Home draws it up to 800 wide, so it is not too big in pixels; the saving is in how the file is stored. Tried on 2026-12-22, by size only and not judged by eye: re-saving without loss gives 1,079 kB, which is not enough; a palette of 256 colors gives 88 kB; WebP at quality 90 gives 57 kB. Pick the smallest form that cannot be told from the original on Home at full width, aim for under 200 kB, and do the same for `logo512.png`. Put before-and-after screenshots in the pull request. The owner looks before merging.
- **The old name in `pom.xml`.** `<name>` still reads "Nota-POS Backend". Change it. Leave `artifactId` and the Java package `com.notapos` alone: the jar's file name is set separately (`finalName`), and renaming the package would touch every file for nothing.
- **`README.md`.** Read it against how the app is started, packaged and hosted today, and fix what is stale. Add one line that points to `linux-host.md` once S3 has made it.

**Need the owner's yes first** (ask; do not guess):

- **Remove `POST` and `DELETE /api/order-item-modifiers`?** No screen uses them, they skip the ring-in checks, and `CLAUDE.md` already lists them as candidates for removal.
- **Split `CLAUDE.md`?** It is 122 kB and is read in full at the start of every session. The proposal: the rules, the conventions and the current state stay; the long list of known gaps and the descriptions of built features move to files in `Documentation`, each named from `CLAUDE.md` by one line. Nothing is deleted.

**Done when:** lint fails on a `console.log`, the logo is under 200 kB (or the pull request shows why it could not be), and each of the owner's answers is recorded in the pull request, whichever way it went.

## S6. What a real phone showed

On 2026-12-21 the owner opened the app from his phone on the home network. It worked, and in his words it looked janky. That was the first time the phone layout met a real phone. P3 was built in Chromium at a phone's size only.

**Needs from the owner first:** screenshots of what looks wrong, with the phone's model and the browser used. The checklist at the end of `test-host.md` ("Checklist for a real phone") is the route to take, against the server's address.

When they arrive:

1. List every problem in the pull request: one line each, with the screen it is on.
2. Fix what is a defect. For anything that is a matter of taste, ask.
3. Look first where `CLAUDE.md` already expects trouble: the on-screen keyboard covering ADD TO ORDER while a kitchen note is typed, the two-row top bar, the Floor Map, and the short-phone order screen.

A fix that works in Chromium at a phone's size is not proven. The owner checks it on the phone before merging, so each update of the server should carry as many of these as possible.

**Done when:** the owner has gone through the checklist on his phone with the new build and has nothing left on his list, or has agreed what is left for later.

## S7. A demo copy for the link (a proposal first; not approved)

The reason for the server is a link the owner can give his cousin. S4 makes the app work behind a tunnel. It does not decide what the link opens.

Agreed as a direction on 2026-11-22 and never built: a separate demo database that resets every night, one sign-in per role, and a gate that admits only approved email addresses. The gate is Cloudflare's and the owner's.

**Do not build yet. Bring the owner the options first:**

- **A. The link opens the same app and database he tests on.** Nothing to build. A visitor works in his data, and he has to hand over a working PIN.
- **B. A second copy of the app on its own port, with its own database,** refilled each night from the seed file plus one person per role. Visitors cannot spoil his test data, and a mess is gone by morning. It needs a second service, a reset script on a timer, and a way to create the demo people with known PINs: today a new database's first manager must change the starter PIN, and 1234 is refused as anyone's PIN.

Say what B costs in memory against the 512 MB cap and the 16 GB the archive shares, and what in the app would have to change. Then stop and wait for his answer.

## Left alone on purpose

| Not changed | Why |
|---|---|
| PostgreSQL's memory settings | The defaults suit a database this small, and the archive needs the memory more |
| The 512 MB cap | 446 MB in use includes more than the part the cap covers. Look again after a day of real use, with numbers |
| The connection pool (10) and the refresh timers | Right for a handful of devices. S2 makes each request cheaper, which helps more |
| Java 25 | Ubuntu's default, but the project is built and tested on 21 |
| PostgreSQL 16 on the laptop, 18 on the server | Both are supported for years. S1a makes CI test both, which is the part that was missing |
| Docker | Not needed for one jar, and it would bypass parts of the server's firewall |
| The 10-second database `socketTimeout` | Only a concern if the staging drive stalls under the archive. If the log shows database timeouts during a download, report it; do not raise it on a guess |

## For the owner

**Decide:**

1. **Before S3:** may backups live in `/var/backups/notta` on the system drive? You are keeping that drive for the AI agent. They should be small: the made-up year above was a 70 MB database before compression, and yours holds far less. Either way, copy one to your laptop now and then.
2. **For S5:** remove the two unused endpoints, yes or no. Split `CLAUDE.md`, yes or no.
3. **For S7:** whether you want the demo copy at all, once you have seen the options.

**Do:**

1. **After S2 is merged, update the server once.** One new package brings S0, S1 and S2. The migrations run by themselves at the next start, so there is no SQL to type.
2. **Then finish S0's check on your phone.** Your manager already has a PIN, so the new screen will not appear by itself. Run the PIN reset from 2026-12-21 once more (it puts the manager back on 1234), then sign in on the phone with 1234. You should be asked for a new PIN, then the same PIN again, and nothing else, and Home should say "Your new PIN is set."
3. **For S3:** paste the output of `systemctl cat notta` and of `cat ~/notta.sh` to Claude Code.
4. **For S6:** go through the phone checklist, screenshot what looks wrong, and note the phone and the browser.
5. **Still open from 2026-12-21:** with Wi-Fi off on the phone, the page should not load. That confirms the app is reachable from home only.

**After merging:**

- **S3:** replace the service file by hand, following the new guide. Keep a copy of the old one first.
- **S4:** nothing changes until you add the three settings.

## When all are merged

Update the order-of-work table in `phase-2-plan.md`, keep this file as the record in `Documentation`, and mark each step done with its pull request number. What is next in that plan is still P4, which starts with decision D8.
