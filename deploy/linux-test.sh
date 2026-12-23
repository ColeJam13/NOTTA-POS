#!/usr/bin/env bash
# ============================================================================
# Tests for the Linux scripts in deploy/linux
# ============================================================================
# WHAT: Starts a throwaway PostgreSQL in Docker, fills it the way the app would
#       (the real migrations and the demo data), and runs the real scripts:
#         - shellcheck, a program that reads shell scripts for mistakes
#         - backup-notta.sh: the backup, who may read it, how many are kept, and
#           every way it should refuse or fail without spoiling an older backup
#         - a restore into a second database, by the commands in the guide, with
#           the rows of every table counted on both sides
#         - set-manager-pin.sh: its rules, what it changes, and that the PIN is
#           nowhere in the database's log
#       Then it removes the container. CI runs this on PostgreSQL 16 and 18.
#
# WHAT IT DOES NOT COVER: the service and timer files, which need a machine run by
#       systemd. How those were checked is in Documentation/linux-host.md.
#
# NEEDS: Docker. Nothing on this machine is touched: no port is opened, and no
#        database but the container's own is used.
#
# USAGE:  ./deploy/linux-test.sh [PostgreSQL version, 18 unless you say]
# ============================================================================

set -u

FAILED=0
pass() { printf 'PASS  %s\n' "$*"; }
miss() { printf 'FAIL  %s\n' "$*"; FAILED=1; }

# check <what> <wanted> <got>
check() { if [ "$2" = "$3" ]; then pass "$1"; else miss "$1: wanted \"$2\", got \"$3\""; fi; }

# refuses <what> <words it must say> <command...>: the command must fail AND say why
refuses() {
    local what="$1" words="$2" said; shift 2
    if said="$("$@" 2>&1)"; then miss "$what: it did not refuse"
    elif [[ "$said" == *"$words"* ]]; then pass "$what"
    else miss "$what: it stopped, but said: $said"; fi
}

# ============================================================================
# Part 2, inside the container (part 1, further down, starts it and runs this)
# ============================================================================
if [ "${1:-}" = "--inside" ]; then
    LINUX=/repo/deploy/linux
    BACKUPS=/backups                  # A file system of its own, as another drive would be
    cd /

    sql()       { runuser -u postgres -- psql -X -q -A -t -v ON_ERROR_STOP=1 -d "$1" -c "$2"; }
    backup()    { runuser -u postgres -- "$LINUX/backup-notta.sh" "$@"; }
    # Every table with the number of rows in it
    row_counts() {
        sql "$1" "SELECT relname, (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I', relname), false, true, '')))[1] FROM pg_stat_user_tables ORDER BY relname"
    }

    # The database as the app would leave it: its migrations in order, then the demo data
    sql postgres "CREATE USER nottauser"
    sql postgres "CREATE DATABASE notta_pos OWNER nottauser"
    while read -r file; do
        psql -X -q -v ON_ERROR_STOP=1 -U nottauser -d notta_pos -f "$file" > /dev/null || { miss "could not run $file"; exit 1; }
    done < <(printf '%s\n' /repo/backend/src/main/resources/db/migration/V*.sql | sort -V; echo /repo/backend/peach-blossom-seed-data.sql)

    # Four people. These hashes were made by the app itself: Ben's PIN is 2222 and Old Al's is
    # 8642. (The same made-up PINs for the rest; nobody signs in here.)
    # shellcheck disable=SC2016
    BEN='$2a$06$g.hr.w.5OGG3YyYwRPcPH.leROKdUCkdIWXhnexLs3NHtcGZYUJ8m'
    # shellcheck disable=SC2016
    AL='$2a$06$A3ddLAC2Z.GvOhEHdnYmD.VTCJ3wl8ePHen/AxGfAo.tGWrUmriDC'
    sql notta_pos "INSERT INTO staff (staff_id, name, role, pin_hash, is_active, must_change_pin, created_at) VALUES
        (1, 'Manager', 'manager', '$AL', true, true, now()), (2, 'Ana O''Neil', 'manager', '$AL', true, false, now()),
        (3, 'Ben', 'server', '$BEN', true, false, now()), (4, 'Old Al', 'manager', '$AL', false, false, now())"
    sql notta_pos "INSERT INTO staff_sessions (token_hash, staff_id, name, role, created_at, last_used_at) VALUES
        ('a', 1, 'Manager', 'manager', now(), now()), ('b', 1, 'Manager', 'manager', now(), now()), ('c', 2, 'Ana', 'manager', now(), now())"

    echo "--- backing up"
    refuses "no folder named"                  "say which folder"         backup
    refuses "a folder that is not there"       "is its drive mounted"     backup /backups/nowhere
    refuses "a folder on the system drive"     "on the system drive"      backup /srv
    refuses "a read-only drive"                "cannot be written to"     backup /readonly
    refuses "run by another account"           "as the postgres account"  "$LINUX/backup-notta.sh" "$BACKUPS"

    # The folder as the guide makes it: its group is the owner's ("mail" stands in for it here)
    chown postgres:mail "$BACKUPS"; chmod 2750 "$BACKUPS"
    # Fifteen older backups, and one the owner renamed to keep
    for day in {01..15}; do touch "$BACKUPS/notta_pos-202501${day}-083000-utc.dump"; done
    touch "$BACKUPS/notta_pos-before-the-big-update.dump"

    # First every way to fail. After all of them, the older files must still be there.
    refuses "a second backup at the same time" "another backup is running" \
        flock "$BACKUPS" runuser -u postgres -- "$LINUX/backup-notta.sh" "$BACKUPS"
    sql postgres "ALTER DATABASE notta_pos RENAME TO away"
    refuses "no database to back up"           "pg_dump stopped"          backup "$BACKUPS"
    sql postgres "CREATE DATABASE notta_pos"
    refuses "an empty database"                "no orders table"          backup "$BACKUPS"
    sql postgres "DROP DATABASE notta_pos"
    sql postgres "ALTER DATABASE away RENAME TO notta_pos"
    # A pg_dump that says all is well and leaves half a file
    mkdir /tmp/fake
    # shellcheck disable=SC2016
    printf '#!/bin/bash\nfor a in "$@"; do case "$a" in --file=*) head -c 500 /dev/urandom > "${a#--file=}";; esac; done\n' > /tmp/fake/pg_dump
    chmod 755 /tmp/fake /tmp/fake/pg_dump
    refuses "a file that cannot be read back"  "could not be read back" \
        runuser -u postgres -- env PATH="/tmp/fake:$PATH" "$LINUX/backup-notta.sh" "$BACKUPS"
    check "after five failures every older backup is still there, and nothing unfinished" "16" "$(find "$BACKUPS" -type f | wc -l)"

    if backup "$BACKUPS"; then pass "a backup is made"; else miss "the backup failed"; fi
    MADE="$(find "$BACKUPS" -name 'notta_pos-20*-utc.dump' | sort | tail -n 1)"
    check "fourteen are kept" "14" "$(find "$BACKUPS" -name 'notta_pos-20*-utc.dump' | wc -l)"
    check "the oldest went first" "$BACKUPS/notta_pos-20250103-083000-utc.dump" "$(find "$BACKUPS" -name 'notta_pos-20*-utc.dump' | sort | head -n 1)"
    check "one renamed by hand is never removed" "yes" "$([ -f "$BACKUPS/notta_pos-before-the-big-update.dump" ] && echo yes)"
    check "postgres may write it, the owner's group may read it, nobody else" "postgres mail 640" "$(stat -c '%U %G %a' "$MADE")"

    echo "--- putting it back"
    row_counts notta_pos > /tmp/before
    runuser -u postgres -- createdb --owner=nottauser notta_pos_restored
    if runuser -u postgres -- pg_restore --exit-on-error --dbname=notta_pos_restored "$MADE"; then pass "it goes into a second database"; else miss "pg_restore failed"; fi
    row_counts notta_pos_restored > /tmp/after
    check "every table has the rows it had ($(wc -l < /tmp/after) tables)" "$(cat /tmp/before)" "$(cat /tmp/after)"
    [ "$(wc -l < /tmp/after)" -ge 18 ] || miss "only $(wc -l < /tmp/after) tables were compared"
    # The app's own user must own the tables, or it could not use them. And the ID counters must
    # have come along, or the first new row would be refused with "duplicate key".
    if psql -X -q -v ON_ERROR_STOP=1 -U nottauser -d notta_pos_restored -c "INSERT INTO menu_items (name, price, category, is_active, created_at) VALUES ('Test', 1, 'Mains', true, now())"; then
        pass "the app's user can add to it"
    else miss "the app's user cannot add to the restored database"; fi

    echo "--- a manager's new PIN"
    set_pin()  { printf '%s\n' "$@" | "$LINUX/set-manager-pin.sh"; }      # Each argument is one line typed
    everyone() { sql notta_pos "SELECT staff_id, pin_hash, must_change_pin FROM staff ORDER BY 1"; sql notta_pos "SELECT session_id FROM staff_sessions ORDER BY 1"; }
    everyone > /tmp/before
    # The list is by name: 1 is Ana O'Neil, 2 is Manager. Old Al does not work here now.
    refuses "without sudo"                     "run it with sudo"         runuser -u postgres -- "$LINUX/set-manager-pin.sh"
    refuses "a number that is not on the list" "not on the list"          set_pin 3
    refuses "a word instead of a number"       "not on the list"          set_pin Manager
    refuses "the starter PIN"                  "starter PIN"              set_pin 2 1234 1234
    refuses "three digits"                     "exactly four digits"      set_pin 2 777 777
    refuses "a letter"                         "exactly four digits"      set_pin 2 77a7 77a7
    refuses "two different PINs"               "were not the same"        set_pin 2 7391 7319
    refuses "a PIN somebody else has"          "already in use"           set_pin 2 2222 2222
    everyone > /tmp/after
    check "after eight refusals nothing has changed" "$(cat /tmp/before)" "$(cat /tmp/after)"

    # Ana and Old Al hold 8642. Only people who work here count, so take it from Ana first.
    if set_pin 1 5150 5150 > /dev/null; then pass "Ana gets a new PIN"; else miss "the first change failed"; fi
    if SAID="$(set_pin 2 8642 8642 2>&1)"; then pass "a PIN only a former employee had can be used"; else miss "the second change failed: $SAID"; fi
    check "the PIN is not shown" "" "$(grep -o 8642 <<< "$SAID")"
    HASH="$(sql notta_pos "SELECT pin_hash FROM staff WHERE staff_id = 1")"
    # shellcheck disable=SC2016
    check "what was saved is that PIN's hash, of the app's kind" "yes" \
        "$(HASH="$HASH" perl -e 'my $h = $ENV{HASH}; print "yes" if $h =~ /^\$2a\$06\$.{53}$/ && crypt("8642", $h) eq $h')"
    check "no new PIN is asked for at sign-in" "f" "$(sql notta_pos "SELECT must_change_pin FROM staff WHERE staff_id = 1")"
    check "both managers are signed out everywhere" "0" "$(sql notta_pos "SELECT count(*) FROM staff_sessions")"
    check "nobody else was touched" "$BEN $AL" "$(sql notta_pos "SELECT string_agg(pin_hash, ' ' ORDER BY staff_id) FROM staff WHERE staff_id IN (3, 4)")"
    sql notta_pos "UPDATE staff SET is_active = false WHERE staff_id = 1"
    if SAID="$(set_pin 6284 6284 2>&1)" && [[ "$SAID" != *"more than one"* ]]; then pass "with one manager it does not ask which"; else miss "one manager: $SAID"; fi

    sql notta_pos "SELECT 'the log is on'" > /dev/null
    exit "$FAILED"
fi

# ============================================================================
# Part 1, on this machine: read the scripts, then start the container
# ============================================================================
VERSION="${1:-18}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1

command -v docker > /dev/null || { echo "This needs Docker."; exit 1; }

echo "--- reading the scripts"
read_scripts() {
    if command -v shellcheck > /dev/null; then
        shellcheck deploy/linux/*.sh deploy/linux-test.sh
    else
        docker run --rm -v "$ROOT:/repo:ro" -w /repo koalaman/shellcheck:v0.11.0 \
            deploy/linux/notta.sh deploy/linux/backup-notta.sh deploy/linux/set-manager-pin.sh deploy/linux-test.sh
    fi
}
if read_scripts; then pass "shellcheck finds nothing"; else miss "shellcheck (above)"; fi
# A Windows line ending in a script gives "bad interpreter" on Linux (.gitattributes prevents it)
check "every file has Linux line endings" "" "$(grep -l $'\r' deploy/linux/*)"

# The container writes every statement to its log, which is harsher than a real server's
# settings: if the PIN reached the database at all, it would be in there.
NAME="notta-linux-test-$$"
docker run -d --rm --name "$NAME" -v "$ROOT:/repo:ro" --tmpfs /backups --tmpfs /readonly:ro \
    -e POSTGRES_PASSWORD=only-for-this-test "postgres:$VERSION" \
    -c log_statement=all -c log_min_duration_statement=0 > /dev/null || { echo "Could not start PostgreSQL $VERSION."; exit 1; }
trap 'docker stop --time 1 "$NAME" > /dev/null' EXIT
# -h localhost: while it is being set up, the database answers on its socket only
for _ in {1..120}; do docker exec "$NAME" pg_isready -q -h localhost && break; sleep 0.5; done
echo "--- on $(docker exec "$NAME" postgres --version)"

docker exec "$NAME" bash /repo/deploy/linux-test.sh --inside || FAILED=1

# "SELECT 'the log is on'" was the last thing asked. Seeing it shows the log would have had the PIN.
LOG="$(docker logs "$NAME" 2>&1)"
check "the database's log was on" "yes" "$([[ "$LOG" == *"the log is on"* ]] && echo yes)"
# As whole words: 5150 is also part of some times and process numbers. A PIN would be in quotes.
check "no new PIN, and no new hash, is in it" "" "$(grep -oE "'(5150|8642|6284)'|SET pin_hash = .*" <<< "$LOG" | head -n 3)"

echo ""
if [ "$FAILED" = "0" ]; then echo "The Linux scripts work on PostgreSQL $VERSION."; else echo "Something above FAILED."; fi
exit "$FAILED"
