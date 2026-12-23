#!/usr/bin/env bash
# ============================================================================
# Give a manager a new PIN, from the server
# ============================================================================
# WHAT: The way back in when a manager has forgotten their PIN and no other
#       manager can sign in to change it on the STAFF screen. It asks for a new
#       PIN twice, saves it, and signs that manager out on every device.
#
# USAGE:  sudo set-manager-pin.sh        (the app can stay running)
#
# WHY IT NEEDS sudo: it changes the database as PostgreSQL's own "postgres"
#       account. Anyone who can do that on this machine could change the PIN
#       anyway, so the script opens no door that was closed.
#
# WHERE THE PIN GOES: nowhere but this script's memory. It is not shown while you
#       type, not put on a command line (other people on the machine can list
#       those), and not sent to the database, which might write it to its log.
#       Only its hash is: a scrambled form a PIN can be checked against.
#
# THE RULES are the app's own (StaffService): four digits, not the starter PIN
#       1234, and not the PIN of anybody else who works here now.
# ============================================================================

# -e: stop at the first command that fails. -u: a misspelled variable is an error.
# pipefail: "a | b" fails if either of them does.
set -euo pipefail

# Plain character rules, so that [0-9] below means those ten digits and nothing else
export LC_ALL=C

DATABASE="notta_pos"
PORT=5432

fail() { printf '\nNothing was changed: %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || fail "run it with sudo:  sudo $0"

# The postgres account may not enter your home folder, and would complain about it
cd /

# Even a hash of a 4-digit PIN should not be in a log, so ask PostgreSQL to write none of
# this script's statements to its own, whatever its settings are.
export PGOPTIONS="-c log_statement=none -c log_min_duration_statement=-1 -c log_min_error_statement=panic"

# Run the SQL that is piped in, as the postgres account, and print bare rows with a tab
# between columns. (-X: ignore personal psql settings. ON_ERROR_STOP: an error is a failure.)
ask_database() {
    runuser -u postgres -- psql -X -q -A -t -F $'\t' -v ON_ERROR_STOP=1 --port="$PORT" --dbname="$DATABASE"
}

# ----------------------------------------------------------------------------
# 1. Which manager
# ----------------------------------------------------------------------------
ROWS="$(echo "SELECT staff_id, name FROM staff WHERE is_active AND role = 'manager' ORDER BY name, staff_id;" | ask_database)" \
    || fail "the database could not be read (above). Is it running?"
[ -n "$ROWS" ] || fail "there is no active manager. (A new database gets one the first time the app starts.)"

mapfile -t MANAGERS <<< "$ROWS"       # One line of the answer per place in a list
PICKED="${MANAGERS[0]}"
if [ "${#MANAGERS[@]}" -gt 1 ]; then
    echo "There is more than one manager:"
    for i in "${!MANAGERS[@]}"; do
        # ${x#*$'\t'} is what comes after the tab: the name
        printf '  %d. %s\n' "$((i + 1))" "${MANAGERS[$i]#*$'\t'}"
    done
    read -r -p "Whose PIN? Type the number: " CHOICE
    if ! [[ "$CHOICE" =~ ^[1-9][0-9]{0,3}$ ]] || [ "$CHOICE" -gt "${#MANAGERS[@]}" ]; then
        fail "\"$CHOICE\" is not on the list."
    fi
    PICKED="${MANAGERS[$((CHOICE - 1))]}"
fi
STAFF_ID="${PICKED%%$'\t'*}"          # What comes before the tab: the ID
NAME="${PICKED#*$'\t'}"

# ----------------------------------------------------------------------------
# 2. The new PIN, twice
# ----------------------------------------------------------------------------
echo "Choosing a new PIN for ${NAME}. Nothing shows while you type."
read -r -s -p "New PIN (4 digits): " PIN; echo
[[ "$PIN" =~ ^[0-9]{4}$ ]] || fail "a PIN is exactly four digits."
[ "$PIN" != "1234" ] || fail "1234 is the starter PIN and cannot be used."
read -r -s -p "The same PIN again: " AGAIN; echo
[ "$PIN" = "$AGAIN" ] || fail "the two PINs were not the same."

# ----------------------------------------------------------------------------
# 3. Is it somebody else's? If not, make its hash
# ----------------------------------------------------------------------------
# The app keeps PINs as "BCrypt" hashes ("$2a$06$" and 53 more characters). Each has its own
# random part (a "salt"), so two hashes of one PIN differ, and the only way to ask "is this
# PIN taken?" is to try it against each person's hash.
# Perl does it because every Ubuntu has it and its crypt() knows BCrypt. It reads the PIN and
# then the other people's hashes, and prints "taken" or the new hash.
OTHERS="$(echo "SELECT pin_hash FROM staff WHERE is_active AND staff_id <> ${STAFF_ID};" | ask_database)" \
    || fail "the database could not be read (above)."

# printf is part of bash, not a program of its own, so the PIN is on no command line here.
# The $ signs in the single quotes are Perl's, not the shell's.
# shellcheck disable=SC2016
ANSWER="$(printf '%s\n%s\n' "$PIN" "$OTHERS" | perl -e '
    use strict; use warnings;
    chomp(my $pin = <STDIN>);
    while (my $hash = <STDIN>) {
        chomp $hash;
        next if $hash eq "";
        my $tried = crypt($pin, $hash);                    # The same PIN and salt give the same hash
        die "cannot check a hash\n" if !defined $tried || $tried =~ /^\*/;
        if ($tried eq $hash) { print "taken"; exit 0; }
    }
    open(my $random, "<:raw", "/dev/urandom") or die "no random numbers\n";
    read($random, my $bytes, 22) == 22 or die "no random numbers\n";
    my @letters = (".", "/", "A".."Z", "a".."z", "0".."9");        # The 64 characters a salt is written in
    my $salt = join "", map { $letters[ord($_) % 64] } split //, $bytes;
    my $new = crypt($pin, "\$2a\$06\$" . $salt);
    die "cannot make a hash\n" if !defined $new || $new !~ m{^\$2a\$06\$[./A-Za-z0-9]{53}$};
    print $new;
')" || fail "the PIN could not be checked (above)."
[ "$ANSWER" != "taken" ] || fail "that PIN is already in use. Pick a different one."

# ----------------------------------------------------------------------------
# 4. Save it, and sign them out everywhere
# ----------------------------------------------------------------------------
# One statement, so both happen or neither does. It counts the people it changed: none, if
# the manager was deactivated or given another role since step 1.
CHANGED="$(printf "
    WITH changed AS (
        UPDATE staff SET pin_hash = '%s', must_change_pin = false
        WHERE staff_id = %s AND is_active AND role = 'manager'
        RETURNING staff_id
    ), signed_out AS (
        DELETE FROM staff_sessions WHERE staff_id IN (SELECT staff_id FROM changed)
    )
    SELECT count(*) FROM changed;" "$ANSWER" "$STAFF_ID" | ask_database)" || fail "the database refused it (above)."
[ "$CHANGED" = "1" ] || fail "${NAME} is no longer an active manager."

echo ""
echo "Done. ${NAME} can sign in with the new PIN and is signed out everywhere else."
echo "If the PIN pad says to wait, wrong PINs paused it: five minutes at most."
