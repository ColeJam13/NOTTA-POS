#!/usr/bin/env bash
# ============================================================================
# Save a copy of NOTTA's database to a file
# ============================================================================
# WHAT: Writes everything in the database (menu, tables, staff, every order and
#       payment) to one file in the folder it is given:
#           notta_pos-20261223-093000-utc.dump
#       and keeps the newest 14 of those. The app can stay running.
#
# HOW:  notta-backup.service runs it, every night and whenever you say
#           sudo systemctl start notta-backup
#       It runs as the "postgres" account, which the database lets in without a
#       password. Putting a backup back: Documentation/linux-host.md
#
# TWO PROMISES:
#       1. A file with a backup's name is a whole backup. It is written under
#          another name (unfinished.partial) and renamed only when it is finished
#          and has been read back.
#       2. An old backup is only removed after a new one has succeeded. If backups
#          start failing, the last good ones stay.
#
# WHO MAY READ THEM: the files hold the hashes of everybody's PIN, and a 4-digit PIN
#       can be worked out from its hash. The "postgres" account and the folder's
#       group may read them (the guide makes that group your own), nobody else.
#
# USAGE:  backup-notta.sh <folder>
# ============================================================================

# -e: stop at the first command that fails. -u: a misspelled variable is an error.
# pipefail: "a | b" fails if either of them does.
set -euo pipefail

DATABASE="notta_pos"
PORT=5432
KEEP=14                               # How many backups to keep

fail() { printf 'NO BACKUP WAS MADE: %s\n' "$*" >&2; exit 1; }

FOLDER="${1:-}"
[ -n "$FOLDER" ] || fail "say which folder to put it in. Usage: $0 <folder>"
[ "$(id -un)" = "postgres" ] || fail "this must run as the postgres account. Use: sudo systemctl start notta-backup"

# ----------------------------------------------------------------------------
# 1. Is the folder a good place?
# ----------------------------------------------------------------------------
# The folder is never created here. If a drive is not mounted, its folders are gone, and
# making one would quietly put the backups on the system drive.
[ -d "$FOLDER" ] || fail "there is no folder $FOLDER (is its drive mounted?)"

# "stat -c %d" prints a number for the file system a folder is on. The same number as "/"
# means the system drive, where the owner does not want them. (A second partition of the
# system's own disk has another number, so that one would not be noticed.)
[ "$(stat -c %d "$FOLDER")" != "$(stat -c %d /)" ] || fail "$FOLDER is on the system drive. Choose a folder on another drive."
[ -w "$FOLDER" ] || fail "$FOLDER cannot be written to (a read-only drive, or a folder the postgres account does not own)"

# One at a time: a lock on the folder itself, let go of by itself when this script ends
exec 9< "$FOLDER"
flock -n 9 || fail "another backup is running"

# ----------------------------------------------------------------------------
# 2. Write it under a temporary name, look at it, then give it its real name
# ----------------------------------------------------------------------------
# Files made from here on: the owner may read and write, the group may read, others nothing
umask 027

# The time is UTC so that the names always sort oldest to newest, clock changes included
FINISHED="${FOLDER:?}/${DATABASE:?}-$(date -u +%Y%m%d-%H%M%S)-utc.dump"

# The unfinished file always has the same name, so one left by a power cut is simply written
# over next time. However this script ends, it leaves none behind. (${NAME:?} stops the script
# if the variable is empty: nothing here may ever remove a path it did not mean to.)
PARTIAL="${FOLDER:?}/unfinished.partial"
trap 'rm -f "${PARTIAL:?}"' EXIT

# "custom" is PostgreSQL's own compressed format, the one pg_restore reads
pg_dump --port="$PORT" --format=custom --file="$PARTIAL" "$DATABASE" || fail "pg_dump stopped with an error (above)"

# Read its list of contents back. A cut-off file has none, and a backup of the wrong or an
# empty database would not have the orders in it.
CONTENTS="$(pg_restore --list "$PARTIAL")" || fail "the file could not be read back"
[[ "$CONTENTS" == *"TABLE DATA public orders "* ]] || fail "the file has no orders table in it. Is \"$DATABASE\" the app's database?"

mv "$PARTIAL" "$FINISHED"
echo "Backed up to $FINISHED ($(du -h "$FINISHED" | cut -f1))"

# ----------------------------------------------------------------------------
# 3. Now that there is a new one, remove the oldest beyond the number to keep
# ----------------------------------------------------------------------------
# The shell lists matching names in order, and these names sort by time. Only names this
# script makes are looked at: a copy you renamed yourself is never removed.
BACKUPS=("${FOLDER:?}/${DATABASE:?}"-[0-9]*-[0-9]*-utc.dump)
for (( i = 0; i < ${#BACKUPS[@]} - KEEP; i++ )); do
    rm -f "${BACKUPS[$i]:?}"
    echo "Removed the oldest, $(basename "${BACKUPS[$i]}")"
done
