# NOTTA-POS: fixes and tuning for pandorasbox (work order)

Written 2026-12-21 for the owner, against `main` at `237e492` (the merge of #303). Read `CLAUDE.md` first; its working rules and conventions apply to every step here.

## What the owner asked for

Fix the bugs found while putting the app on his home server, and tune it for that machine.

## Before you start

- **You work in the repository only.** The owner runs every command on the server himself. Do not connect to it, and do not ask for a password or a settings file from it.
- **An earlier clean-up order may exist.** `v1-cleanup-brief.md` (steps C1 to C3) was written in chat and is not in the repository. S1 below takes over three of its items: query logging, compression and `robots.txt`. Leave the rest of it alone.
- **Check the facts below against the current files** before each step. If one is wrong, say so in the pull request.

## The server this is for

| | |
|---|---|
| Machine | Ubuntu Server 26.04, Intel i5-12500 (6 cores, 12 threads), 16 GB memory. Server clock on UTC |
| App | `/mnt/staging/notta/app`: the jar, `application-local.properties`, `VERSION.txt`, the demo data. Runs as the Linux account `notta`, which cannot log in |
| Service | `/etc/systemd/system/notta.service`. Starts at boot, restarts 10 seconds after a crash, needs `/mnt/staging` mounted |
| Java | 21, started with `-Xmx512m -Duser.timezone=America/New_York` |
| Database | PostgreSQL 18.7, data in `/mnt/staging/notta/postgres-18`, reachable only from the machine itself |
| Measured | 446 MB of memory about 3 minutes after the first start; starts in 3.9 seconds |
| Shares with | A large file archive that keeps the staging drive and the internet connection busy for hours at a time |
| Reached from | The home network on port 8080. Later, a Cloudflare tunnel |

It holds made-up data only. It is a test host, not a live restaurant.

## Steps

One pull request per step, in this order, each branched from an up-to-date `main` and merged by the owner before the next begins (working rules 1 and 10).

| Step | What | Size |
|---|---|---|
| S0 | Choosing a new PIN: a screen that misleads people | Small |
| S1 | Demo data counters, quiet logs, compression, `robots.txt` | Small |
| S2 | Database indexes | Small |
| S3 | Linux service, backup and guide | Medium |
| S4 | Ready for a tunnel | Medium |

## S0. Choosing a new PIN

**Do this first.** On 2026-12-21 the owner could not set a new manager PIN on his own server because of it.

### What goes wrong

After signing in with 1234, the screen (`views/ChangePin`) says "You signed in with the starter PIN. Choose a PIN of your own to continue." The pad under it is headed "ENTER YOUR CURRENT PIN". People read the sentence, which is an instruction, and type their new PIN. The screen accepts it as the current one without checking, and every message after that is about the wrong thing.

This matches what he reported. Replayed on the real component, with a stand-in backend that follows the rules in `StaffService.changeOwnPin`. The real PIN is 1234 and the wanted one is 5678:

| Typed | What the person means | What the screen says next |
|---|---|---|
| 5678 | My new PIN | CHOOSE A NEW PIN |
| 5678 | My new PIN again | "The new PIN must be different from the current one." |
| 1234 | Fine, the old one | ENTER THE NEW PIN AGAIN |
| 1234 | The old one again | "That is not your current PIN." and back to the start |

Nothing was saved, though it looks as if something was. Each trip to the end also counts as a wrong PIN, so five of them pause the device. Typed in the order the screen intends (1234, 5678, 5678), the change works. The backend rules are right and stay as they are.

### The fix

1. **Failing test first:** the four entries above, in `ChangePin.test.jsx`.
2. **Don't ask for the current PIN straight after sign-in.** The person typed it seconds ago. Keep it in memory (never in browser storage) from the sign-in screen to this one, and send it as `currentPin`. Forget it on sign-out and as soon as the PIN is changed. The backend still gets its proof. The person sees two steps, new PIN and new PIN again, which is what the sentence tells them to do.
3. **After a page reload the PIN is no longer in memory,** so the current one has to be asked for. In that case say so and nothing else: "First, enter the PIN you signed in with." Do not show "Choose a PIN" until that step.
4. **Say which step this is** ("Step 1 of 2") and offer START AGAIN beside SIGN OUT.
5. **Messages name the mistake.** If the new PIN equals the one typed as current: "That is the same as the PIN you entered as your current one. Start again if you mixed them up."
6. **Say when it worked.** Today the app simply opens. Show "Your new PIN is set" once.

**Done when:** the new test passes, the starter-PIN path takes two entries, the reload path takes three, and the owner has done it himself on a phone.

## S1. Demo data counters and packaged-app defaults

### The bug

`peach-blossom-seed-data.sql` sets IDs by hand in five tables and never moves each table's counter (the PostgreSQL sequence that hands out the next ID). The first row added afterwards asks for ID 1, which is taken, and fails with "duplicate key".

Reproduced on PostgreSQL 16 with all nine migrations and the seed file loaded:

| Table | Highest ID | Counter |
|---|---|---|
| `prep_stations` | 2 | never used |
| `modifier_groups` | 8 | never used |
| `modifiers` | 33 | never used |
| `menu_items` | 52 | never used |
| `menu_item_modifier_groups` | 14 | never used |
| `tables` | 39 | 39, correct |

No screen adds rows to those five tables today, so nobody has met it. The API can, and a menu editor would.

### The fix

1. **Failing test first** (rule 13): load the seed file into a fresh database, then create one row in each of the five tables. All five must fail before the fix and pass after it.
2. **The seed file** moves the five counters past the highest ID at its end. This covers new databases.
3. **A migration, `V10`,** does the same for databases that already hold the demo data: the owner's laptop and the server. It must do nothing harmful on an empty table, and must never move a counter backwards. Test an empty database, one with the demo data, and one whose counter is already ahead.

Both are needed. On a new database the migrations run before the seed file is loaded, so `V10` alone would find nothing to fix.

### Defaults in the packaged app

- **Query logging off by default.** `application.properties` sets `spring.jpa.show-sql=true`, `org.hibernate.SQL` at `DEBUG` and `BasicBinder` at `TRACE`. The packaged jar uses that same file, and `TimerScheduledTask` queries the database every second, so an idle server still writes a query to its log each second. Make quiet the default. Show how to switch it back on for development as commented lines in `application-local.properties.example`.
- **Compress responses** (`server.compression`), for text only. Check that the app's script, its stylesheet and JSON answers arrive compressed.
- **`robots.txt` refuses search engines.** Today it allows everything.

**Done when:** the new tests pass, a packaged jar left idle for a minute logs no queries, and the known gap about compression is gone from `CLAUDE.md`.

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

On today's nearly empty database nobody will notice a difference. The cost of waiting grows with every order kept. All five indexes together took 9 MB for that year.

**Build:** one migration, `V11`, with these five:

- `order_items (order_id)`
- `order_items (is_locked, delay_expires_at)`
- `payments (order_id)`
- `order_item_modifiers (order_item_id)`
- `orders (status, closed_at)`

Use an ordinary two-column index for the edit-window query, not a partial one (`WHERE is_locked = false`). The query passes `is_locked` as a parameter, and PostgreSQL cannot always match a parameter to a partial index.

**Done when:** a test confirms the five indexes exist after the migrations run, and the pull request shows `EXPLAIN` output for the first query using its index on a database with enough rows for the choice to matter.

## S3. Linux service, backup and guide

**Needs from the owner first:** the output of `systemctl cat notta`, pasted to you. The working service file exists only on the server. It holds no password. Start from it; do not write a new one from scratch.

Add a `deploy/linux` folder and have `package.sh` copy it into the package, as it does for `deploy/windows`. Keep Linux line endings; `package.sh` converts the Windows files only.

### The service file

Keep what works: the account, the memory cap, the time zone, the restart rule and the requirement that staging is mounted. That last one matters. If the drive is missing, `/mnt/staging` is an empty folder on the system drive, and anything written there lands in the wrong place.

Add:

- **Start after PostgreSQL.** The app stops at start-up if the database is not answering.
- **`-XX:+ExitOnOutOfMemoryError`.** Without it, a Java program that runs out of memory can limp on half-working. With it, the program stops and the service restarts it clean.
- **Limits on what it can touch:** no new privileges, a read-only view of the system, its own temporary folder, no view of home folders, and the archive drives and `/mnt/pandora` hidden. systemd has a setting for each. Comment every line with what it prevents.

### Backups

A script and a daily systemd timer. There is no backup today, and the database sits on a drive that also carries heavy archive traffic.

- **Run it as the `postgres` account** over the local socket. PostgreSQL trusts that account by its Linux identity, so no password is stored in the script.
- **Write to a different drive from the database.** Proposed: `/var/backups/notta` on the system drive, keeping the newest 14. **This is the owner's decision (see below).**
- Write to a temporary name and rename on success, so a failed backup never looks like a good one. Delete old copies only after a new one succeeds.
- The files hold staff PIN hashes. The owner's login may read them, so he can copy them to his laptop. Other accounts may not.
- **Prove a restore:** back up, restore into a second empty database, compare row counts. A backup nobody has restored is a guess.

### A way back in

A manager who forgets their PIN has no way in if no other manager can sign in. Add a script, `set-manager-pin.sh`, run on the server by someone with `sudo`:

- It asks for the new PIN twice without showing it, and never puts it in a command line or a log.
- It applies the app's own rules: four digits, not 1234, not in use by another active person.
- If there is more than one active manager, it lists them by name and asks which.
- It signs that person out everywhere.

The owner was given a hand-pasted version of this on 2026-12-21, tested on PostgreSQL 16. It borrows PostgreSQL's `pgcrypto` extension inside one transaction and removes it again, so nothing is left in the database.

### The guide

`Documentation/linux-host.md`, in the style of `test-host.md`: first install, updating (back up first, every time), restoring, reading the log, and undoing an update. Say near the top which parts have run on the real server and which have not.

**Done when:** the service file passes `systemd-analyze verify`, the scripts pass `shellcheck`, the restore is proven, and the package contains the Linux files.

## S4. Ready for a tunnel

Later the app will sit behind Cloudflare Tunnel. A small program on the server, `cloudflared`, receives requests from Cloudflare and passes them to `http://localhost:8080`. Seen from the backend, every visitor then comes from the machine itself, over plain HTTP.

Two problems are expected. Both come from reading the code and **neither has been seen happening**, so prove each one first:

1. **Sign-in is refused.** The browser sends `Origin: https://...` and the backend sees `http`. Spring compares the two, decides the request is from another site, and checks it against `notta.cors.allowed-origins`, which does not list it.
2. **The wrong-PIN pause hits everyone.** `SignInGuard` counts per address, and every visitor has the same one.

The expected fix is settings only:

| Setting | Value |
|---|---|
| `server.forward-headers-strategy` | `native` |
| `server.tomcat.remoteip.internal-proxies` | `127.0.0.0/8, ::1/128` |
| `server.tomcat.remoteip.remote-ip-header` | `CF-Connecting-IP` |

The second one is a security setting. Its default also trusts `192.168.0.0/16`, so any device on the home Wi-Fi could send a made-up address with each guess and never be paused.

**Build:**

- Add the three as commented lines in `application-local.properties.example`, with a plain explanation. They stay off by default.
- Extend `deploy/smoke-test.sh` to run the real jar both ways, with a public-looking host name, `X-Forwarded-Proto: https` and `CF-Connecting-IP`:
  1. Settings off: sign-in is refused. If it is not, this brief is wrong; say so and stop.
  2. Settings on: the same sign-in works.
  3. Settings on: five wrong PINs from one visitor address pause that address, and a second visitor address is not paused.
  4. Settings on: a request arriving at the machine's own network address, not `localhost`, with a made-up `CF-Connecting-IP`, is counted under its real address.
- Update rule 5 in `test-host.md` and the known gap in `CLAUDE.md` about proxies.

Installing `cloudflared`, choosing who may visit, and starting the tunnel are the owner's, and are not part of this step. This does not settle D8, which is about HTTPS inside a restaurant.

## Left alone on purpose

| Not changed | Why |
|---|---|
| PostgreSQL's memory settings | The defaults suit a database this small, and the archive needs the memory more |
| The 512 MB cap | 446 MB in use includes more than the part the cap covers. Look again after a day of real use, with numbers |
| The connection pool (10) and the refresh timers | Right for a handful of devices. S2 makes each request cheaper, which helps more |
| Java 25 | Ubuntu's default, but the project is built and tested on 21 |
| Docker | Not needed for one jar, and it would bypass parts of the server's firewall |
| The 10-second database `socketTimeout` | Only a concern if the staging drive stalls under the archive. If the log shows database timeouts during a download, report it; do not raise it on a guess |

## For the owner

**Decide before S3:** may backups live in `/var/backups/notta` on the system drive? You are keeping that drive for the AI agent. They should be small: the made-up year above was a 70 MB database before compression, and yours holds far less. Either way, copy one to your laptop now and then.

**After merging:**

- **S0, S1 and S2:** build a new package, back up, and update the server. The migrations run by themselves at the next start, so there is no SQL to type.
- **S3:** replace the service file by hand, following the new guide.
- **S4:** nothing changes until you add the three settings.

## When all five are merged

Update the order-of-work table in `phase-2-plan.md`, keep this file as the record in `Documentation`, and mark each step done with its pull request number.
