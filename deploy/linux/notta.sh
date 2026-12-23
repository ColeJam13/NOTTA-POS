#!/usr/bin/env bash
# Start, stop or check NOTTA and its database.
# Usage: ~/notta.sh start | stop | restart | status
#
# The owner's script, as it has run on the real server since 2026-12-21. One thing
# is different here: the address for a phone is worked out instead of written in.

DB="postgresql@18-main"               # the database service (18 is PostgreSQL's version)
APP="notta"                           # the NOTTA service
LOCAL="http://localhost:8080/"        # how this server reaches NOTTA
# How your phone reaches it: this machine's own address on the home network. "hostname -I"
# lists every address the machine has and this takes the first. If it prints the wrong
# one, write yours in, for example: HOME_ADDRESS="http://192.168.1.50:8080"
HOME_ADDRESS="http://$(hostname -I | cut -d' ' -f1):8080"

start() {
  # NOTTA's files and database live on this drive, so stop here if it's missing
  if ! mountpoint -q /mnt/staging; then
    echo "NOT STARTED: /mnt/staging is not mounted."; return 1
  fi

  # Database first: NOTTA quits at start-up if it can't reach it
  echo "Starting the database..."
  sudo systemctl start "$DB" || return 1
  for _ in {1..30}; do pg_isready -q -h localhost -p 5432 && break; sleep 1; done
  if ! pg_isready -q -h localhost -p 5432; then
    echo "The database isn't answering. See: sudo journalctl -u $DB -n 50 --no-pager"; return 1
  fi

  # Then NOTTA. Wait until it really serves its page, not just until it launches
  echo "Starting NOTTA..."
  sudo systemctl start "$APP" || return 1
  for _ in {1..60}; do
    if curl -sf -o /dev/null "$LOCAL"; then echo "Ready: $HOME_ADDRESS"; return 0; fi
    sleep 1
  done
  echo "NOTTA isn't answering. See: sudo journalctl -u $APP -n 50 --no-pager"; return 1
}

stop() {
  # The other way round: NOTTA first, so it can finish with the database
  echo "Stopping NOTTA..."
  sudo systemctl stop "$APP" || return 1
  echo "Stopping the database..."
  sudo systemctl stop "$DB" || return 1
  echo "Both stopped."
}

status() {
  echo "Database: $(systemctl is-active "$DB")"
  echo "NOTTA:    $(systemctl is-active "$APP")"
  if curl -sf -o /dev/null "$LOCAL"; then echo "Page:     answering"; else echo "Page:     not answering"; fi
}

case "${1:-}" in
  start)   start ;;
  stop)    stop ;;
  restart) stop && start ;;
  status)  status ;;
  *)       echo "Usage: $0 start | stop | restart | status"; exit 1 ;;
esac
