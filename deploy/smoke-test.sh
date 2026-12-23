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
#         9. refuse a sign-in that comes through a tunnel, as long as nobody
#            has told it that there is one
#       Then it stops the jar, starts it again with the three tunnel settings
#       from application-local.properties.example switched on, and checks that
#        10. a sign-in through the tunnel works
#        11. wrong PINs pause the visitor who typed them and nobody else
#        12. a device on the home network cannot dodge the pause by making up
#            an address
#       and stops it for good.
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
JAR_PID=""
pass() { printf 'PASS  %s\n' "$*"; }
miss() { printf 'FAIL  %s\n' "$*"; FAILED=1; }

stop_jar() {
    [ -n "$JAR_PID" ] || return 0
    kill "$JAR_PID" 2>/dev/null
    wait "$JAR_PID" 2>/dev/null
    JAR_PID=""
}

# Whatever happens below, stop the jar and remove the folder on the way out
# shellcheck disable=SC2329   # It is used: "trap" below calls it when the script ends
cleanup() {
    stop_jar
    rm -rf "${WORK_DIR:?}"
}
trap cleanup EXIT

# Start the jar and wait for it to say it has started (up to 90 seconds), or to stop trying.
# It starts twice in this script; each start begins a new log.
start_jar() {
    (cd "$WORK_DIR" && exec java -jar "$JAR" "--server.port=${PORT}") > "$LOG" 2>&1 &
    JAR_PID=$!
    for _ in $(seq 1 90); do
        if grep -q "Started NotaPosApplication" "$LOG"; then return 0; fi
        if ! kill -0 "$JAR_PID" 2>/dev/null; then break; fi
        sleep 1
    done
    echo "FAIL  the jar did not start. The end of its log:"
    tail -n 30 "$LOG"
    exit 1
}

start_jar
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

# ----------------------------------------------------------------------------
# Behind a tunnel
# ----------------------------------------------------------------------------
# With Cloudflare Tunnel, a program on the server (cloudflared) receives every visitor's
# request and passes it on to http://localhost:8080. The app then sees only that program: plain
# HTTP, from this machine. What the visitor really used is in headers cloudflared adds.
# The requests below carry those headers. No tunnel is involved.

# tunnel_sign_in <visitor's address> <PIN>: prints the status code of a sign-in as the app would
# get it through a tunnel at https://notta.example.com
tunnel_sign_in() {
    curl -s -o /dev/null -w '%{http_code}' -X POST "http://127.0.0.1:${PORT}/api/staff/sign-in" \
        -H 'Host: notta.example.com' -H 'Origin: https://notta.example.com' \
        -H 'X-Forwarded-Proto: https' -H "CF-Connecting-IP: $1" \
        -H 'Content-Type: application/json' -d "{\"pin\":\"$2\"}"
}

# 9. Not told about a tunnel: the browser says https, the app sees http, and it takes the
# request for one from another site. This is why the settings are needed at all.
STATUS="$(tunnel_sign_in 203.0.113.10 1234)"
if [ "$STATUS" = "403" ]; then
    pass "without the tunnel settings, a sign-in through a tunnel is refused (403)"
else
    miss "without the tunnel settings, a sign-in through a tunnel answered ${STATUS} (expected 403)"
fi

# Start again with the settings on. They are taken from the example file, by removing the "#"
# as its reader would, so that what is tested is what is handed out.
stop_jar
grep -E '^#server\.(forward-headers-strategy|tomcat\.remoteip\.)' "${ROOT}/backend/application-local.properties.example" \
    | sed 's/^#//' > "${WORK_DIR}/application-local.properties"
SETTINGS="$(wc -l < "${WORK_DIR}/application-local.properties")"
[ "$SETTINGS" = "3" ] || miss "application-local.properties.example holds ${SETTINGS} tunnel settings (expected 3)"
start_jar

# 10. The same sign-in again
STATUS="$(tunnel_sign_in 203.0.113.10 1234)"
if [ "$STATUS" = "200" ]; then
    pass "with them, the same sign-in works"
else
    miss "with the tunnel settings, a sign-in through a tunnel answered ${STATUS} (expected 200)"
fi

# 11. Five wrong PINs pause a device. Two visitors must be two devices: the first is paused
# (429, even for the right PIN) and the second is not.
for guess in 9991 9992 9993 9994 9995; do tunnel_sign_in 203.0.113.10 "$guess" > /dev/null; done
FIRST="$(tunnel_sign_in 203.0.113.10 1234)"
SECOND="$(tunnel_sign_in 203.0.113.20 1234)"
if [ "$FIRST" = "429" ] && [ "$SECOND" = "200" ]; then
    pass "five wrong PINs pause that visitor (429) and not the next one (200)"
else
    miss "after five wrong PINs that visitor got ${FIRST} (expected 429) and another got ${SECOND} (expected 200)"
fi

# 12. A device on the home network talks to the app directly, at the machine's own address, and
# can write any header it likes. The app must not believe it: with a new made-up address for
# every guess, all five still count against the one real address.
# (This is what "internal-proxies" is for. Left at its default, this check fails.)
OWN_ADDRESS="$(hostname -I | cut -d' ' -f1)"
direct_sign_in() {
    curl -s -o /dev/null -w '%{http_code}' -X POST "http://${OWN_ADDRESS}:${PORT}/api/staff/sign-in" \
        -H "CF-Connecting-IP: $1" -H 'Content-Type: application/json' -d "{\"pin\":\"$2\"}"
}
if [ -z "$OWN_ADDRESS" ]; then
    miss "this machine has no network address, so made-up addresses could not be checked"
else
    for n in 1 2 3 4 5; do direct_sign_in "198.51.100.${n}" "999${n}" > /dev/null; done
    STATUS="$(direct_sign_in 198.51.100.6 1234)"
    if [ "$STATUS" = "429" ]; then
        pass "a device on the home network is paused whatever address it makes up (429)"
    else
        miss "a device on the home network that makes up addresses answered ${STATUS} after five wrong PINs (expected 429)"
    fi
fi

echo ""
if [ "$FAILED" = "0" ]; then
    echo "The package works."
else
    echo "The package does NOT work. The end of the jar's log:"
    tail -n 20 "$LOG"
fi
exit "$FAILED"
