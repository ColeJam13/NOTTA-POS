#!/usr/bin/env bash
# ============================================================================
# NOTTA-POS package smoke test
# ============================================================================
# WHAT: Starts the packaged jar (the one ./package.sh makes) the way the test
#       host starts it, as one program, and checks from the outside that it
#       does what a package must do:
#         1. hand the sign-in page to someone who is not signed in
#         2. hand over the script that page names, marked "keep for a year"
#         3. still refuse the API to someone who is not signed in
#         4. accept the first manager's PIN, and say it must be changed
#         5. send the script, the stylesheet, and the API's answers compressed
#         6. ask search engines to stay away
#         7. do all of that without writing its database queries to the log
#         8. say which PostgreSQL it found itself talking to, and, when a
#            version was asked for, be on that one
#       Then it stops the jar.
#
# WHY:  A "smoke test" is the quick check that a thing switches on at all,
#       before any careful testing. The unit and integration tests run the
#       code; none of them runs the FILE that is copied to another machine.
#       A jar built without the screens in it, or one that cannot start
#       outside the project folder, passes every other test. CI runs this
#       after ./package.sh so that cannot go unnoticed.
#
# NEEDS: a PostgreSQL database that is EMPTY (check 4 expects a brand-new
#        database, whose first manager still has PIN 1234), and the settings
#        to reach it, given the way a server gives them, for example:
#
#   SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/notta_pos \
#   SPRING_DATASOURCE_USERNAME=nottauser NOTTA_DB_PASSWORD=... \
#   ./deploy/smoke-test.sh
#
# Do not point it at a database you care about: it starts the app against it.
#
# USAGE:  ./deploy/smoke-test.sh [path-to-jar] [port]
#         defaults: release/notta-pos/notta-pos.jar and port 8099
#
#         EXPECT_POSTGRES=18 ./deploy/smoke-test.sh
#         also fails unless the database is PostgreSQL 18 (any 18.x). CI runs
#         this script once against 16 and once against 18 and sets this each
#         time, so that neither run can quietly be the other version.
# ============================================================================

set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAR="${1:-${ROOT}/release/notta-pos/notta-pos.jar}"
PORT="${2:-8099}"
APP="http://localhost:${PORT}"

[ -f "$JAR" ] || { echo "No jar at ${JAR}. Run ./package.sh first."; exit 1; }
JAR="$(cd "$(dirname "$JAR")" && pwd)/$(basename "$JAR")"       # A full path, because the next step changes folder

# Start from an empty folder that is NOT the project, as the other machine would:
# this is what shows that the jar needs nothing from the folders it was built in.
WORK_DIR="$(mktemp -d)"
LOG="${WORK_DIR}/smoke-test.log"

FAILED=0
pass() { printf 'PASS  %s\n' "$*"; }
miss() { printf 'FAIL  %s\n' "$*"; FAILED=1; }

(cd "$WORK_DIR" && exec java -jar "$JAR" "--server.port=${PORT}") > "$LOG" 2>&1 &
JAR_PID=$!

# Whatever happens below, stop the jar and remove the folder on the way out
cleanup() {
    kill "$JAR_PID" 2>/dev/null
    wait "$JAR_PID" 2>/dev/null
    rm -rf "$WORK_DIR"
}
trap cleanup EXIT

# Wait for the app to say it has started (up to 90 seconds), or to stop trying
STARTED=0
for _ in $(seq 1 90); do
    if grep -q "Started NotaPosApplication" "$LOG"; then STARTED=1; break; fi
    if ! kill -0 "$JAR_PID" 2>/dev/null; then break; fi
    sleep 1
done
if [ "$STARTED" != "1" ]; then
    echo "FAIL  the jar did not start. The end of its log:"
    tail -n 30 "$LOG"
    exit 1
fi
pass "the jar starts by itself, from an empty folder"

# curl -s: quiet. -o: where to put the body. -w '%{http_code}': print the status code.

# 1. The sign-in page, with no sign-in
STATUS="$(curl -s -o "${WORK_DIR}/index.html" -w '%{http_code}' "${APP}/")"
if [ "$STATUS" = "200" ] && grep -q '<div id="root">' "${WORK_DIR}/index.html"; then
    pass "the sign-in page is served to someone who is not signed in"
else
    miss "GET / answered ${STATUS}, or the page is not the app's (expected 200 and the app's page)"
fi

# 2. The script the page names, and how long a device may keep it
SCRIPT_PATH="$(grep -o '/assets/[^"]*\.js' "${WORK_DIR}/index.html" | head -n 1)"
if [ -z "$SCRIPT_PATH" ]; then
    miss "the page names no script under /assets"
else
    HEADERS="$(curl -s -o /dev/null -D - "${APP}${SCRIPT_PATH}" | tr -d '\r')"
    if printf '%s' "$HEADERS" | grep -q '^HTTP/[0-9.]* 200' && printf '%s' "$HEADERS" | grep -qi '^cache-control:.*immutable'; then
        pass "the app's script (${SCRIPT_PATH}) is served, and a device may keep it"
    else
        miss "the app's script (${SCRIPT_PATH}) was not served with 200 and an immutable Cache-Control"
    fi
fi

# 3. The API is still closed to someone who is not signed in
STATUS="$(curl -s -o /dev/null -w '%{http_code}' "${APP}/api/tables")"
if [ "$STATUS" = "401" ]; then
    pass "the API refuses a request with no sign-in (401)"
else
    miss "GET /api/tables with no sign-in answered ${STATUS} (expected 401)"
fi

# 4. A brand-new database: the first manager signs in with 1234 and is told to change it
BODY="$(curl -s -X POST "${APP}/api/staff/sign-in" -H 'Content-Type: application/json' -d '{"pin":"1234"}')"
if printf '%s' "$BODY" | grep -q '"token"' && printf '%s' "$BODY" | grep -q '"mustChangePin":true'; then
    pass "the first manager can sign in, and must choose a new PIN"
else
    miss "signing in with the starter PIN did not answer with a token and mustChangePin (is the database empty?)"
fi

# 5. Compression: a browser says "Accept-Encoding: gzip", and the answer says it was used.
# --compressed is NOT used: curl would then undo it silently, and this looks for the header.
# is_compressed <what it is> <curl arguments...>
is_compressed() {
    local what="$1"; shift
    if curl -s -o /dev/null -D - -H 'Accept-Encoding: gzip' "$@" | tr -d '\r' | grep -qi '^content-encoding: *gzip'; then
        pass "${what} is sent compressed"
    else
        miss "${what} was not sent compressed (no Content-Encoding: gzip)"
    fi
}
STYLE_PATH="$(grep -o '/assets/[^"]*\.css' "${WORK_DIR}/index.html" | head -n 1)"
is_compressed "the app's script" "${APP}${SCRIPT_PATH}"
is_compressed "the app's stylesheet" "${APP}${STYLE_PATH}"
is_compressed "an answer from the API (JSON)" -X POST "${APP}/api/staff/sign-in" -H 'Content-Type: application/json' -d '{"pin":"1234"}'

# 6. Search engines are asked to stay away from every page ("Disallow:" alone would allow all)
if curl -s "${APP}/robots.txt" | tr -d '\r' | grep -qx 'Disallow: /'; then
    pass "robots.txt asks search engines to stay away"
else
    miss "robots.txt does not say \"Disallow: /\""
fi

# 7. The log holds no queries. By now the app has run plenty: starting, signing in, and the
# task that looks for expired edit windows, which runs every second from the fifth on.
sleep 7
QUERIES="$(grep -cE '^Hibernate:|org\.hibernate\.SQL|org\.hibernate\.orm\.jdbc\.bind' "$LOG")"
if [ "$QUERIES" = "0" ]; then
    pass "the log holds no database queries"
else
    miss "the log holds ${QUERIES} lines of database queries (an idle server would add more every second)"
fi

# 8. Which PostgreSQL the jar found itself talking to. Flyway (which runs the migrations at
# start-up) writes it into the log: "Database: jdbc:postgresql://... (PostgreSQL 18.7)".
# grep -o keeps only the part in brackets; the rest strips it down to "18.7".
DB_VERSION="$(grep -o '(PostgreSQL [0-9][0-9.]*)' "$LOG" | head -n 1 | tr -d '()' | cut -d' ' -f2)"
EXPECTED="${EXPECT_POSTGRES:-}"
if [ -z "$DB_VERSION" ]; then
    # Nothing to compare with. That only matters when a version was asked for.
    if [ -n "$EXPECTED" ]; then
        miss "the log does not say which PostgreSQL the jar started against (PostgreSQL ${EXPECTED} was asked for)"
    else
        echo "NOTE  the log does not say which PostgreSQL the jar started against"
    fi
elif [ -z "$EXPECTED" ]; then
    pass "the database is PostgreSQL ${DB_VERSION}"
# "18" is met by 18.7 (${DB_VERSION%%.*} is the part before the first dot); "18.7" only by 18.7
elif [ "$DB_VERSION" = "$EXPECTED" ] || [ "${DB_VERSION%%.*}" = "$EXPECTED" ]; then
    pass "the database is PostgreSQL ${DB_VERSION}, the version asked for (${EXPECTED})"
else
    miss "the database is PostgreSQL ${DB_VERSION}, but PostgreSQL ${EXPECTED} was asked for"
fi

echo ""
if [ "$FAILED" = "0" ]; then
    echo "The package works."
else
    echo "The package does NOT work. The end of the jar's log:"
    tail -n 20 "$LOG"
fi
exit "$FAILED"
