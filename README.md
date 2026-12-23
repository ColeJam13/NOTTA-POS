# NOTTA-POS

**NottaPOS**
- Designed to be a no-frills Point of Sale system that prioritizes the work-flow of the people on the floor and recognize
pain points not addressed in other systems.

**Phase 1 In Progress:**
- Full-stack application: Spring Boot backend, React frontend
- PostgreSQL database with tables, orders, items, modifiers, and payments
- Fully operational POS system that matches industry standards
- Server-Savior feature: delay system on each order to prevent multiple ticket revisions from making it to the kitchen

**Phase 2 Future Features:**
- Kitchen display system integration
- 86'd item tracking and communication
- Server challenges and performance leaderboards
- Real-time sales analytics

**Phase 3 Stretch Goals:**
- Localized hardware for data hosting to prevent any downtime
- Personal knowledge database written in plain langauge for troubleshooting without endless customer service phone calls
- Inventory tracking by analyzing items sold for both FoH and BoH stocking

## What works today

- **Sign-in:** each person signs in with a 4-digit PIN. Their role (server, bartender, host, kitchen, manager) decides which screens they see. Managers add staff and set PINs on the Staff screen. Too many wrong PINs pause sign-in on that terminal for up to five minutes; a manager can release it from the Staff screen.
- **Floor Map:** tap a table to open or reopen its order.
- **Create Order:** ring in items, choose modifiers, add kitchen notes, save a draft, or send.
- **The edit window:** after Send, items wait 15 seconds before they lock and reach the kitchen. Adding, changing, or removing an item restarts the window; SEND NOW ends it.
- **Active Orders:** front-of-house and kitchen views of every open order, with modifiers and notes. The kitchen starts and completes items.
- **Close Order:** the check (subtotal, tax, total) is worked out by the backend; pay by cash, credit, debit, or gift card, with a tip.
- **Tables and Quick Orders:** open and closed checks. The tip on a closed check is shown to the person who opened it and to managers.
- **Settings (managers):** the restaurant's template, the look every terminal is drawn in. There is one so far (8-Bit); the system that previews and switches them is built, with a gallery that shows every piece of the app in every state in the template on screen.
- **Financials:** revenue, tips, and payment methods for today, this week, this month, or a custom range.

Challenges is a mock-up with sample data. See `CLAUDE.md` for the build plan and the known gaps.

## Running it

You need Java 21, Maven, Node.js 22 or 24 (20.19 is the oldest that works), and PostgreSQL.

Once the first-time setup below is done, one command starts everything:

```bash
./start.sh
```

It starts the database if it is not running, then the backend and the frontend, and opens the app in your browser. Press Ctrl+C in that terminal to stop it all. If something does not start, the script says what, and the full output is in `logs/backend.log` and `logs/frontend.log`.

To stop being asked for your computer password every time, tell PostgreSQL to start with the machine (once):

```bash
sudo systemctl enable postgresql
```

### First-time setup

**1. Database.** Create a database and a user. Pick your own password. On PostgreSQL 15 or newer the user also needs permission to create tables:

```sql
CREATE DATABASE notta_pos;
CREATE USER nottauser WITH PASSWORD 'pick-a-password';
GRANT ALL PRIVILEGES ON DATABASE notta_pos TO nottauser;
\c notta_pos
GRANT CREATE ON SCHEMA public TO nottauser;
```

**2. Tell the app the password.** The password is not kept in git. Copy the example settings file and put your password in the copy:

```bash
cp backend/application-local.properties.example backend/application-local.properties
```

Git ignores `backend/application-local.properties`, so it stays on your computer.

**3. Start the app** with `./start.sh`. The first start creates the tables.

**4. Sign in.** The app opens on a PIN pad. A new database starts with one person: a manager whose PIN is **1234**. Sign in with it and the app asks you to choose a new PIN before it shows anything else. Then open STAFF and add your staff, each with a role and a PIN of their own.

**5. Demo data.** With the app started once, load the demo restaurant's menu, modifiers, and tables:

```bash
psql -h localhost -U nottauser -d notta_pos -f backend/peach-blossom-seed-data.sql
```

### Starting the pieces by hand

`./start.sh` runs these for you. They are here for when you want the backend's output in front of you.

```bash
cd backend && mvn spring-boot:run
```

```bash
cd frontend && npm install && npm start
```

The backend is on port 8080 and the frontend on port 3000. Open http://localhost:3000.

### Using it from another device

To open the app from a tablet on the same network, two settings need the address of the computer running it (for example `192.168.1.50`):

- `frontend/.env.local`: `VITE_API_URL=http://192.168.1.50:8080` (where the frontend finds the backend)
- `backend/src/main/resources/application.properties`: add `http://192.168.1.50:3000` to `notta.cors.allowed-origins` (which addresses the backend answers)

## Running it on another machine (one file)

For a machine that is only going to *use* the app (a home test host, and later a restaurant's back-office computer), the app is packaged as one file with the screens inside it. That machine needs Java and PostgreSQL, not Node.js or Maven, and there is one address to open.

```bash
./package.sh
```

This leaves `release/notta-pos/` (and the same folder zipped): `notta-pos.jar`, Windows start and backup scripts, a Linux service with a nightly backup (in the folder `linux`), the settings file to fill in, the seed data, and the guides. Started with `java -jar notta-pos.jar`, it serves the screens and the API together at `http://<that machine>:8080`.

**`Documentation/test-host.md`** is the step-by-step for a Windows machine with nothing installed, including the firewall rule, backups, and updating. **`Documentation/linux-host.md`** is the same for an Ubuntu server, where the app runs as a service.

## Tests

```bash
cd backend && mvn test
```

```bash
cd frontend && npm test
```

```bash
cd frontend && npm run lint
```

The backend's repository tests start a PostgreSQL container, so Docker must be running. All of these run on every pull request (`.github/workflows/ci.yml`), along with the frontend build.
