# Running NOTTA-POS on a Linux server

How to run the app on a Linux machine at home as a service: it starts with the machine, comes back by itself after a crash, and is backed up every night. Written for Ubuntu Server 26.04. (For a Windows machine, see `test-host.md`.)

The app is **one file**, `notta-pos.jar`, with the screens inside it. It needs Java to run and PostgreSQL to keep its data. Phones and tablets on the same Wi-Fi open `http://<the server's address>:8080`.

**If the app already runs on your server** with a service file of your own, go to "Moving a running server onto these files". The first install is not for you.

## What has been run where

| | On the real server | On a copy of it |
|---|---|---|
| The app as a service, PostgreSQL 18 on the staging drive, port 8080 open to the home network | Yes, since 2026-12-21, with the service file these are based on | Yes |
| `notta.sh` (start, stop, restart, status) | Yes, since 2026-12-21. One line is different here: it works out the address it prints | Yes |
| This `notta.service` (read-only view, archive drives hidden, stops when out of memory) | **Not yet** | Yes |
| The backup, its nightly timer, and putting a backup back | **Not yet** | Yes; the timer was set but not waited for |
| `set-manager-pin.sh` | **Not yet** (an earlier version, pasted as SQL, was) | Yes |
| The three settings for a tunnel | **Not yet** | Yes, on the development machine: behind a stand-in for Cloudflare, with a real browser. Never with Cloudflare itself |
| The first install below, from an empty machine | In parts, by hand | Yes, except the firewall being switched on and the steps on a laptop or a phone |

"A copy of it" is a throwaway Ubuntu 26.04 system with systemd 259, PostgreSQL 18.7, and Java 21, made on the development machine on 2026-12-23. It is not your hardware, your drives, or your network. The scripts are also tested on PostgreSQL 16 and 18 on every pull request (`deploy/linux-test.sh`).

## Rules for the server

1. **Home network only.** Do not forward a port to it on the router. The firewall rule below lets in the home network and nothing else.
2. **Choose the first manager's PIN before the port is opened.** A new database has one manager whose PIN is 1234, and that is written in this public repository.
3. **Back up before every update.** An update can change the database's tables, and only a backup undoes that.
4. **Copy the backups to another machine now and then.** They are on the same drive as the database (see "Backups"), so they do not survive that drive.
5. **Nothing in front of it without the settings for it.** The app counts wrong PINs per address. Behind a program that passes requests on, every visitor looks like one device unless the app is told how to read who really asked. For Cloudflare Tunnel see "Behind a Cloudflare Tunnel"; for anything else, the settings there are not the right ones.

## What is where

| What | Where |
|---|---|
| The app, its settings file, `VERSION.txt` | `/mnt/staging/notta/app` |
| The database's files | `/mnt/staging/notta/postgres-18` |
| The backups | `/mnt/staging/notta/backups` |
| The service, the backup job, and its timer | `/etc/systemd/system/`: `notta.service`, `notta-backup.service`, `notta-backup.timer` |
| The backup script and the PIN script | `/usr/local/bin/`: `backup-notta.sh`, `set-manager-pin.sh` |
| The start-and-stop script | your home folder: `notta.sh` |

If your drive has another name, change it in every command here and in the three service files, which say at the top what to change. The same goes for the PostgreSQL version: `18` is part of the name of its service (`postgresql@18-main`), in `notta.service` twice, in `notta-backup.service` once, and at the top of `notta.sh`.

## Get the package onto the server

On the development machine, in the project folder, on an up-to-date `main`. Put your own login and the server's address in place of `YOU@SERVER`:

```bash
./package.sh
scp -r release/notta-pos YOU@SERVER:
```

That leaves a folder `notta-pos` in your home folder on the server. The Linux files are in `notta-pos/linux`. Everything below is typed on the server unless it says otherwise.

## Moving a running server onto these files

For a server that already runs the app the way "What is where" says. Nothing here changes the app or its data, and each part can be done on a different day.

### 1. Backups first

Follow "Set up the backups" below, up to and including making one. It does not touch the running app.

### 2. The service file

Keep a copy of the one you have. This is the way back:

```bash
sudo cp /etc/systemd/system/notta.service ~/notta.service.before
```

Compare the settings in the two (`grep` leaves the comments out). A line starting `<` is only in yours, `>` only in the new one. Anything of yours that the new one lacks (another path, another setting) belongs in the new one before you go on:

```bash
diff <(grep -vE '^(#|$)' ~/notta.service.before) <(grep -vE '^(#|$)' ~/notta-pos/linux/notta.service)
```

Ask systemd to look for mistakes. No answer means it found none:

```bash
systemd-analyze verify ~/notta-pos/linux/notta.service
```

Put it in place and restart the app. People stay signed in:

```bash
sudo install -m 644 ~/notta-pos/linux/notta.service /etc/systemd/system/notta.service
sudo systemctl daemon-reload
sudo systemctl restart notta
```

Give it ten seconds, then:

```bash
~/notta.sh status
```

It should say `active`, `active`, `answering`.

### 3. If the app does not come up

Read why. The last lines are the ones that matter:

```bash
sudo journalctl -u notta -n 50 --no-pager
```

"Failed to set up mount namespacing" names a folder in the service file that does not exist on your server. "Failed at step EXEC" means Java is not where the `ExecStart` line says.

Put your old file back:

```bash
sudo cp ~/notta.service.before /etc/systemd/system/notta.service
sudo systemctl daemon-reload
sudo systemctl restart notta
```

### 4. Make the database wait for its drive

The app waits for `/mnt/staging` to be mounted. PostgreSQL's own service does not know its files are there, so at a slow start of the machine it could be started too early, fail, and stay down. Two lines tell it. They take effect at the next start of the machine:

```bash
sudo mkdir -p /etc/systemd/system/postgresql@18-main.service.d
printf '[Unit]\nRequiresMountsFor=/mnt/staging\n' | sudo tee /etc/systemd/system/postgresql@18-main.service.d/drive.conf
sudo systemctl daemon-reload
```

To undo it, remove that `drive.conf` and run the last line again.

## First install

For a machine that has never run the app. The drive must be mounted at `/mnt/staging`.

### Step 1. Java and PostgreSQL

PostgreSQL makes a database area on the system drive when it is installed. The second and third lines tell it not to, because this one goes on the staging drive.

```bash
sudo apt update && sudo apt install -y postgresql-common
sudo mkdir -p /etc/postgresql-common/createcluster.d
printf 'create_main_cluster = false\n' | sudo tee /etc/postgresql-common/createcluster.d/notta.conf
sudo apt install -y openjdk-21-jre-headless postgresql-18
```

Check that it listened. This should print a line of headings and nothing under it:

```bash
pg_lsclusters
```

### Step 2. The app's account and folders

The app gets a Linux account of its own, which cannot log in.

```bash
sudo useradd --system --no-create-home --shell /usr/sbin/nologin notta
sudo install -d -m 755 /mnt/staging/notta
sudo install -d -o root -g notta -m 750 /mnt/staging/notta/app
sudo install -d -o postgres -g postgres -m 700 /mnt/staging/notta/postgres-18
```

### Step 3. The database

Make the database area on the staging drive, tell it to wait for that drive when the machine starts, and start it:

```bash
sudo pg_createcluster 18 main -d /mnt/staging/notta/postgres-18
sudo mkdir -p /etc/systemd/system/postgresql@18-main.service.d
printf '[Unit]\nRequiresMountsFor=/mnt/staging\n' | sudo tee /etc/systemd/system/postgresql@18-main.service.d/drive.conf
sudo systemctl daemon-reload
sudo systemctl start postgresql@18-main
```

Make the user the app connects as, and its database. The first line asks for a password for that user, twice. Choose one and keep it for step 4; letters and digits only keeps that step simple.

```bash
cd /
sudo -u postgres createuser --pwprompt nottauser
sudo -u postgres createdb --owner=nottauser notta_pos
```

### Step 4. The app and its settings

```bash
sudo install -o root -g notta -m 640 ~/notta-pos/notta-pos.jar ~/notta-pos/VERSION.txt /mnt/staging/notta/app/
sudo install -o root -g notta -m 640 ~/notta-pos/application-local.properties.example /mnt/staging/notta/app/application-local.properties
sudo nano /mnt/staging/notta/app/application-local.properties
```

In the editor, replace `put-your-database-password-here` with the password from step 3. Ctrl+O and Enter saves, Ctrl+X leaves. (A backslash in the password must be typed twice.)

### Step 5. Start it

```bash
sudo install -m 644 ~/notta-pos/linux/notta.service /etc/systemd/system/notta.service
sudo systemctl daemon-reload
sudo systemctl enable notta
install -m 755 ~/notta-pos/linux/notta.sh ~/notta.sh
~/notta.sh start
```

"enable" means "also at every start of the machine". The last line waits until the app answers and says `Ready:` with the address a phone will use. The first start takes a little longer, because it creates the tables.

### Step 6. Choose the first PIN, before anybody else can reach it

The port is not open yet, so use a tunnel: this makes the server's port 8080 appear on your laptop as 8090, through your SSH login. **On the laptop:**

```bash
ssh -L 8090:localhost:8080 YOU@SERVER
```

Leave that open, and on the laptop open http://localhost:8090. Enter **1234**. The app asks for the PIN you want, and for the same PIN again, and then says "Your new PIN is set". If you have not seen that line, the PIN has not changed.

### Step 7. The demo menu and tables (once)

It asks for the password from step 3. Reload the browser afterwards.

```bash
psql -h localhost -U nottauser -d notta_pos -f ~/notta-pos/peach-blossom-seed-data.sql
```

Run a second time, it stops with "duplicate key" errors and adds nothing.

### Step 8. Open port 8080 to the home network only

Find your home network's address range. In the answer, look for the line of your network card, for example `192.168.1.50/24`; the range is then `192.168.1.0/24` (the same first three numbers, then `0/24`).

```bash
ip -4 -brief address
```

The first line keeps your own SSH login working once the firewall is on: do not skip it. Put your range in the second.

```bash
sudo ufw allow OpenSSH
sudo ufw allow from 192.168.1.0/24 to any port 8080 proto tcp
sudo ufw enable
sudo ufw status
```

Check it from outside: with Wi-Fi off on a phone, the address must not load.

### Step 9. The backups, and a phone

Do "Set up the backups" next. Then open the address from step 5 on a phone on the same Wi-Fi and go through "Checklist for a real phone" in `test-host.md`.

## Backups

**Where they are, and what that means.** They go to `/mnt/staging/notta/backups`: not the system drive and not an archive drive (the owner's rule, 2026-12-23). That is the same drive the database is on. Such a backup saves you from a bad update, a mistake, or a damaged database. **It does not save you from that drive failing**, so the copy on your laptop is the other half of this, not an extra.

If the server gets another drive that can be written to, move them there: make the folder as below, and change it on the three lines marked `(folder)` in `notta-backup.service`.

### Set up the backups

The folder. `$(id -gn)` fills in your own group, so that you can read the backups and copy them, and other accounts cannot: they hold everybody's PIN in a form that can be worked out.

```bash
sudo install -d -o postgres -g "$(id -gn)" -m 2750 /mnt/staging/notta/backups
```

The script, the job, and the timer:

```bash
sudo install -m 755 ~/notta-pos/linux/backup-notta.sh ~/notta-pos/linux/set-manager-pin.sh /usr/local/bin/
sudo install -m 644 ~/notta-pos/linux/notta-backup.service ~/notta-pos/linux/notta-backup.timer /etc/systemd/system/
sudo systemctl daemon-reload
```

Make one now. This is also the command to use before every update. It returns when the backup is finished:

```bash
sudo systemctl start notta-backup
ls -lh /mnt/staging/notta/backups
```

Then switch the nightly one on, and see when it will run (half past four in the morning, New York time; the list shows the server's clock):

```bash
sudo systemctl enable --now notta-backup.timer
systemctl list-timers notta-backup
```

### Living with them

- The newest 14 are kept. One you rename (say, to `notta_pos-before-the-big-update.dump`) is never removed.
- The time in a file's name is UTC, four or five hours ahead of New York.
- If a backup fails, nothing old is removed, and nobody is told. Look at the folder now and then: the newest file should be from last night. To see what the job said: `sudo journalctl -u notta-backup -n 20`.

### Copy them to your laptop

**On the laptop.** It copies only what is not there yet, and never removes anything:

```bash
rsync -av YOU@SERVER:/mnt/staging/notta/backups/ ~/notta-backups/
```

Not into the project folder: that repository is public.

### Put a backup back

The backup goes into a second database first, and the two then change names. The database you had is kept until you say otherwise, so every step can be undone. Put the file's real name in the second line.

```bash
cd /
FILE=/mnt/staging/notta/backups/notta_pos-20261223-083000-utc.dump
sudo -u postgres createdb --owner=nottauser notta_pos_restored
sudo -u postgres pg_restore --exit-on-error --dbname=notta_pos_restored "$FILE"
```

Look at what is in it before you use it:

```bash
sudo -u postgres psql -d notta_pos_restored -c "SELECT (SELECT count(*) FROM orders) AS orders, (SELECT count(*) FROM payments) AS payments, (SELECT count(*) FROM menu_items) AS menu_items, (SELECT max(created_at) FROM orders) AS newest_order"
```

Stop the app, change the names, and start it:

```bash
sudo systemctl stop notta
sudo -u postgres psql -c 'ALTER DATABASE notta_pos RENAME TO notta_pos_before_restore'
sudo -u postgres psql -c 'ALTER DATABASE notta_pos_restored RENAME TO notta_pos'
~/notta.sh start
```

When you are sure you no longer need the one it replaced, remove it. This cannot be undone:

```bash
sudo -u postgres dropdb notta_pos_before_restore
```

Doing the first two blocks once, on an ordinary day, is how you find out that your backups work. Remove the trial afterwards with `sudo -u postgres dropdb notta_pos_restored`.

## Updating to a newer package

1. Copy the new package over (see "Get the package onto the server").
2. **Back up.** Every time.

```bash
sudo systemctl start notta-backup
```

3. Stop the app, keep the version you have, and put the new one in:

```bash
sudo systemctl stop notta
sudo cp -p /mnt/staging/notta/app/notta-pos.jar /mnt/staging/notta/app/notta-pos.jar.before
sudo cp -p /mnt/staging/notta/app/VERSION.txt /mnt/staging/notta/app/VERSION.txt.before
sudo install -o root -g notta -m 640 ~/notta-pos/notta-pos.jar ~/notta-pos/VERSION.txt /mnt/staging/notta/app/
~/notta.sh start
```

If the new version changes the database's tables, it does that by itself during this first start. To see it: `sudo journalctl -u notta -n 100 --no-pager | grep Migrating`.

If the files in `linux` changed too (the pull request says so), install them again with the commands above.

### Undoing an update

An older app does not belong on a database a newer one has changed. It may refuse to start, or it may start with nothing but a warning in the log and go wrong later. So the two go back together:

1. Do the first two blocks of "Put a backup back", with the backup you made in step 2.
2. Do the third block, but before its last line put the older app back:

```bash
sudo mv /mnt/staging/notta/app/notta-pos.jar.before /mnt/staging/notta/app/notta-pos.jar
sudo mv /mnt/staging/notta/app/VERSION.txt.before /mnt/staging/notta/app/VERSION.txt
```

Everything rung in since that backup is in `notta_pos_before_restore` and not in the app.

## Behind a Cloudflare Tunnel

Not needed for using the app at home. A tunnel lets people reach it from outside without a port being opened on the router: a program on the server, `cloudflared`, keeps a connection open to Cloudflare and passes each visitor's request to `http://localhost:8080`. Setting one up is not in this guide. What the **app** needs is.

### Before the tunnel: who may visit

**Decide this first, and switch it on before the address works.** Cloudflare Access can ask each visitor to prove who they are before anything reaches the app. Without it:

- A PIN is four digits. The app pauses an address after five wrong ones, but somebody on the internet can use many addresses.
- 40 wrong PINs within ten minutes, from any addresses together, pause sign-in for **everybody** for a minute. At home that takes someone on your Wi-Fi. With an open tunnel, anyone in the world could do it, as often as they like. (People already signed in are not affected.)

Also:

- **Use a name of its own**, such as `notta.your-domain.com`, not `your-domain.com` itself. Over https the app tells browsers "only ever use https for this name and every name under it", and they remember it for a year. On a bare domain that would cover your other sites as well.
- Leave the "Remove visitor IP headers" option in Cloudflare off. With it on, the app cannot tell visitors apart.

### The three settings

They are in `application-local.properties.example`, with what each one does. Open the app's own settings file:

```bash
sudo nano /mnt/staging/notta/app/application-local.properties
```

and add these three lines, all of them, exactly as they are:

```properties
server.forward-headers-strategy=native
server.tomcat.remoteip.internal-proxies=127.0.0.0/8,::1/128
server.tomcat.remoteip.remote-ip-header=CF-Connecting-IP
```

Then restart the app:

```bash
sudo systemctl restart notta
```

Phones at home go on using the server's own address as before, and are counted by their own addresses. The settings do no harm while there is no tunnel.

### Check it without a tunnel

This sends a sign-in dressed the way a tunnel would send it, with a PIN nobody should have:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost:8080/api/staff/sign-in -H 'Host: notta.example.com' -H 'Origin: https://notta.example.com' -H 'X-Forwarded-Proto: https' -H 'CF-Connecting-IP: 203.0.113.10' -H 'Content-Type: application/json' -d '{"pin":"0000"}'
```

- `401` is right: the app read the headers, looked at the PIN, and did not know it.
- `403` means the settings are not on (or one of them is misspelled).

When the tunnel is running, type five wrong PINs on a phone with Wi-Fi off. The Staff screen, on another device, should list that phone's own address under PAUSED TERMINALS, not `127.0.0.1`.

## When a manager forgets their PIN

If another manager can sign in, they set a new one on the STAFF screen. If nobody can:

```bash
sudo set-manager-pin.sh
```

It asks which manager (if there is more than one) and for the new PIN twice, showing nothing as you type. The app's rules hold: four digits, not 1234, and not somebody else's. That manager is signed out everywhere. The app can stay running.

## Every day

```bash
~/notta.sh status
```

`start`, `stop`, and `restart` work the same way. `stop` also stops the database, so a backup cannot be made until `start`.

**The log.** What the app has said lately, and what it is saying now (Ctrl+C leaves):

```bash
sudo journalctl -u notta -n 50 --no-pager
sudo journalctl -u notta -f
```

## If something goes wrong

| What you see | Likely cause, and what to do |
|---|---|
| `NOTTA:    activating` | The app stopped at start-up and is trying again every 10 seconds. Read the log. |
| `Connection to localhost:5432 refused` in the log | The database is down. `~/notta.sh start` starts it first; `sudo journalctl -u postgresql@18-main -n 50` says why it is not. |
| `password authentication failed for user "nottauser"` | The password in `application-local.properties` is not the one from step 3. |
| `Schema-validation` or `Migration checksum mismatch` | An older jar on a newer database, or the reverse. See "Undoing an update". |
| `Failed to set up mount namespacing` | A folder named in the service file is not on this machine. The line says which. |
| `status=3` and `Terminating due to java.lang.OutOfMemoryError` | The app ran out of its 512 MB and was started fresh. Once is a curiosity; if it repeats, report it. |
| `NO BACKUP WAS MADE:` in the backup's log | The rest of that line says why. |
| `Job for notta-backup.service failed` | The same: `sudo journalctl -u notta-backup -n 20`. |
| Works on the server, phone says "can't reach this site" | The firewall rule's range (step 8), the phone on mobile data, or a wrong address. `sudo ufw status` lists the rule. |
| Every PIN is refused with a wait | Wrong PINs paused that device, five minutes at most. |
| Through a tunnel, the PIN pad appears but no PIN works, with no wait | The three settings are off. See "Behind a Cloudflare Tunnel". |
| Through a tunnel, one person's wrong PINs pause everybody | The same, or "Remove visitor IP headers" is on in Cloudflare. |

## Checklist for the real server

What nobody has yet seen work there. Please say which did not go as written.

- [ ] `sudo systemctl start notta-backup` made a file in the backups folder, and you can copy it without `sudo`.
- [ ] The morning after, there is a second one, from about 08:30 or 09:30 UTC.
- [ ] The backup went into `notta_pos_restored` and its counts look like your data.
- [ ] `rsync` brought the backups to your laptop.
- [ ] `diff` of the two service files showed nothing of yours missing from the new one.
- [ ] The app started under the new `notta.service`, and a phone still opens it.
- [ ] After a restart of the whole server, `~/notta.sh status` says active, active, answering, with nothing typed.
- [ ] `~/notta.sh start` prints the address your phone uses. If not, write yours in at the top of the script.
- [ ] If you add the settings for a tunnel: the `curl` line under "Check it without a tunnel" answers 401, and a phone at home still signs in.
