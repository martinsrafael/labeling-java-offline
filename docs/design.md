# poc-live-v2: design

Date: 2026-12-09. Status: built. Verified on a Mac on 2026-12-09: full build with the existing tests, v1 install, v2-bad-check rejected with its reason, v5 live with allergens, one-step publish, and the dev mode pages. On that date nothing in poc-live-v2 had run on Windows, including the `javaw` start, the browser opening, and `winsqlite3.dll` with the new synced tables.

poc-live-v2 is a copy of `poc-live-update` with four changes: a dev mode, one-step publishing, generic synced tables, and a station that starts without scripts. The sections below describe the whole system as it is now. [ARCHITECTURE.md](ARCHITECTURE.md) shows it in diagrams.

## Why

Labeling stations run 24/7 on Windows PCs in plants across the US. Every manual update costs a service-desk visit. This PoC tests whether a Java station can take new pages, new Java code, new tables and new data from a server **while it runs**, with no restart, no IT action and nothing the operator has to do or notice. A release that fails must never reach the operator, and a release that misbehaves after going live must roll back by itself.

It follows ADR-0017, "zero-touch hot-updatable station" (kernel + signed hot-loaded module; the file is in the separate `offline-java/poc-offline-java` folder, not in this repository) and reuses the code proven so far:

- `poc-hardware-bridge-java`:
  - COM scale and Zebra printer through Java 25 FFM, with no DLL; it passed on the floor PC on 2026-12-04;
  - `Product` and `Label` records, the label JSON format and seed files;
  - `LabelRenderer`, `Zpl`, `LabelDataFactory`, `WeightLineParser`, `LineAssembler`;
  - the label designer page.
- `poc-offline-java/station-host-java`: SQLite setup (WAL, `synchronous=FULL`, IMMEDIATE transactions), Ed25519 + SHA-256 verification, sync pollers, `StationLock`.
- `poc-offline-java/backend`: Ed25519 signing, client-credential auth, sync endpoints.
- `poc-offline-java/spike`: `FilteringChildFirstClassLoader`, generation swap, Introspector flush, exploded-directory loading. It passed 100 swaps on macOS.

## Goals

The focus, in order: print, read the scale weight, add and remove a menu entry with its page, add and remove a table, sync data from the server's database.

1. **Server app** on a Windows laptop: register products, labels and allergens (create, edit, delete), and publish station releases.
2. **Station kernel** on the Windows PC that has the scale and drives the printer (on a COM port or on the network). It syncs the server's tables into SQLite, and runs the current station module. Its pages:
   - **Print:** live weight from the scale, pick a product and a label, print.
   - **Products:** read-only list; from v5 with each product's allergens.
   - **Labels:** read-only list with a preview.
   - **Support:** versions, sync state, update history, station details and the kernel log.
3. Prove these updates arrive live and invisibly:
   - add a page;
   - remove a page;
   - add a table;
   - remove a table;
   - change data (products, labels, allergens);
   - add or remove a synced table on the server, with no kernel change.
4. Prove the two rollback paths:
   - a release that fails its checks never goes live;
   - a release that fails after going live rolls back to the previous version by itself.
5. Give developers a fast loop: change a page or the module's Java code on a Mac and see it in seconds, with simulated hardware, and publish a work-in-progress build to a test station with one command.

## Non-goals

- Editing on the station. The station is view-only for synced data; data flows server → station only.
- Telemetry upload, the fleet page, staged rollout, per-station hardware config from the server. Production will release to one station first; see [RELEASE.md](RELEASE.md#3-publish-to-a-test-server-first).
- Kernel or Java runtime updates through sync. The kernel is installed and updated by hand only.
- TLS. The kernel has no service installer or kiosk mode of its own: it runs as a plain `javaw` process and opens Edge or Chrome itself. [OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md) has steps to run it as a Windows service with Edge in kiosk mode, not yet tried on a station.
- Authentication on the server's admin pages and upload endpoint. Microsoft SSO was decided on 2026-12-22 and is not built; see [ARCHITECTURE.md](ARCHITECTURE.md#6-security).
- Oracle on the server. The server uses an embedded H2 database file (`server-data.mv.db`), which needs no install on the laptop and no native DLL; Oracle comes later. The station stays on SQLite.

## Anti-goals (fails even if it "works")

- The operator sees an error page, a blank page, a spinner, or loses a half-filled print form because of an update.
- The station needs a restart, a click, or an IT visit to take a release or to roll back.
- A failed or unsigned release runs any of its code against the live system.
- Memory grows with each update (old module versions not freed).

## The two machines

```
 Laptop (server)                                   Station PC (scale on COM, Zebra on COM or IP)
 ┌───────────────────────────────┐   LAN, HTTP     ┌──────────────────────────────────────┐
 │ server app  :4000             │ <── pulls ───── │ station kernel  127.0.0.1:4002       │
 │  admin pages: products,       │                 │  SQLite, sync, module loader, COM/IP │
 │  labels, allergens, releases  │                 │  current module (pages + code + SQL) │
 │  signs + serves releases/data │                 │  browser → http://127.0.0.1:4002     │
 └───────────────────────────────┘                 └──────────────────────────────────────┘
```

- The server listens on all interfaces at `:4000`. The station reaches it at `http://<laptop-ip>:4000`, typed on the station's Setup page. The laptop needs an inbound Windows Firewall rule for TCP 4000 (`netsh advfirewall firewall add rule ...`, in `TEST.md`).
- The station listens only on `127.0.0.1:4002`. The station pulls; the server never connects to the station.
- Company policy on the station blocks `.bat` and `.ps1` files and DLLs unpacked at run time. Nothing in this PoC needs either: both programs start from IntelliJ or from a typed `java`/`javaw` command, and SQLite comes from Windows itself.

## Approaches considered

- **A. Hot-swapped module (chosen by you).** Pages, Java code and SQL migrations ship together as one signed module. The station loads a new version next to the running one, checks it, switches over and frees the old one. This proves new compiled Java can arrive with no restart.
- **B. Descriptors only.** The server sends table definitions and templates as data, and the station renders them generically. It's simpler, but new Java logic could never arrive without a reinstall. Rejected.
- **C. New jar plus restart.** Breaks the no-restart requirement. Rejected.

## Server app (`server/`)

Spring Boot 3.5, Java 25, Thymeleaf pages, built from a copy of `poc-offline-java/backend` (signing, auth, sync endpoints). It finds `keys/`, `releases/` and `server-data.mv.db` relative to its working directory.

**Pages:**

| Page | What it does |
|---|---|
| Products | List, add, edit, delete. Fields from the bridge's `Product` record (EPN, description, GTIN, shelf life, tare, ...). Seeded from the bridge's `products.json`. The form has a row per UP: a checkbox for "packed here" and that UP's own shelf life, pack counts, box tare and target. |
| Labels | List, add, delete, and the bridge's label designer for editing a layout. Seeded from the bridge's `labels/*.json`. |
| Label direction | A label is **Horizontal** or **Vertical**. A vertical label is designed lying on its side and printed a quarter turn clockwise. Each item also has its own direction: left to right, top to bottom, upside down or bottom to top (`rotation` 0, 90, 180, 270 in the label JSON). The item's Left and Top give the top left corner of its outline after turning. |
| Label text | An item's text size is a point size (6 to 72 in the list, default 12, 72 points to the inch) or one of the older named sizes, which follow the label width. Fixed captions are items of their own: `Prod ID` prints `PROD ID`, `Net wt. lbs` prints `NET WT. LBS`, `Use by` prints `USE BY`. `Weight` prints the net weight as a number only, such as `12.34`; `Net weight` still prints `NET WT 12.34 LB`. |
| Label sizes | List, add and delete the sizes offered in the label designer, in inches, width first (1 to 12, up to 2 decimals). A size in use by a label cannot be deleted. Sizes are not synced: a label carries its size as text such as `4 × 5 in`, and the station reads the measures from that text, so a new size needs no release. |
| Workstations | Each station that has reported: its UP, module version, last sync, uploads waiting and last result. Kept in memory, so it empties when the server restarts. |
| Transactions | Closed pallets sent by the stations, with the box labels of each. |
| Allergens | Add, rename and delete allergens, and tick each product's allergens. Seeded from `seed/allergens.json`. |
| Releases | Lists the module builds found in `releases/`, sorted by release sequence. **Publish** makes one the version stations should run; **Roll back to** republishes an older one under a new sequence. An **Upload a release** form adds a zip. When the folder is empty the page shows its path; zips it cannot read are listed with the reason. It also shows the published version and the last version each station reported. |

**Sync API** (the station sends `X-Client-Id` = its station id and the built-in demo secret as `X-Client-Secret`; an Entra ID sign-in is planned):

- Every data request also carries `X-Station-Up`. Without a UP the server knows, `/sync/manifest` and `/sync/data` answer 409 with a sentence the station shows on Support.
- `GET /sync/ups`: the list of UPs, for the dropdown on the station's Setup page. It needs no UP.
- `GET /sync/manifest`: the published module version, its SHA-256 and signature; the data version for the station's UP.
- `GET /sync/module/{version}`: the module zip.
- `GET /sync/data`: one signed JSON snapshot of every synced table, filtered for the station's UP.
- `POST /sync/outbox`: records made on the station (today, closed pallets). The server keeps each kind and id once and answers which it accepted.
- `POST /sync/status`: the station reports its UP, running version, last sync result and how many uploads are waiting. This is only so the Releases and Workstations pages can show it. It is not telemetry and holds no counters.

Upload API: `POST /admin/releases/upload?name=<name>&publish=true&replace=true` with the zip as the body. The server checks that the zip has a readable `module.json`, rewrites its `version` to `<name>` and its `releaseSeq` to one more than the highest release it has, and stores it as `releases/<name>.zip`. A name that was ever published is refused (409), so that one name never stands for two different builds. The one-step publish below uses it. Like the other admin endpoints, it has no authentication.

Synced tables: `server/.../data/SyncedTables.java` lists the tables stations get, each with its key column: `products`, `labels`, `plants`, `allergens`, `product_allergens`. At start-up the server creates each listed table in H2 as `<name>(<key> VARCHAR PRIMARY KEY, json VARCHAR)`. The snapshot has a `tables` list with each table's name and rows (`key`, `json`). When the list changes, the server raises the data version so stations download the new snapshot. Products, labels, `plants` and `product_allergens` are filtered for the station's UP (see One UP per station); `plants` keeps its name but holds one row.

**Data version:** a counter that goes up on every data change and every change to the synced-table list, followed by the UP code, for example `4-VILLARICA`. The station downloads data only when it differs from its own.

**Signing:** the dev Ed25519 key from the backend copy. It signs the SHA-256 of the exact bytes served, when a station asks for the manifest.

## Station kernel (`station-kernel/`)

It's installed once and stays small. It contains:

- Start-up: a shaded jar started with `javaw.exe --enable-native-access=ALL-UNNAMED -Dstation.home=C:\StationKernel -jar C:\StationKernel\station-kernel.jar`. `station.home` is the station folder; without it the working directory is used. The kernel keeps its database, module copies and downloads in `state\` under that folder, and copies everything it prints to the console into `state\kernel.log`. Once it listens, it opens `http://127.0.0.1:4002` in Edge, or Chrome if Edge is not there, or else the default browser; `--no-browser` turns that off.
- Start after login: code that writes the command above to the current user's `Run` registry key exists, but it is off unless the kernel starts with `-Dstation.autostart=true`, because it has never run on Windows. With the property set, Setup shows a **Start automatically after Windows login** checkbox.
- **HTTP server:** JDK `HttpServer` on `127.0.0.1:4002`, one virtual thread per request. Serial work stays on platform threads.
- **SQLite:**
  - the engine is the one Windows ships, `C:\Windows\System32\winsqlite3.dll`, called through Java 25 FFM like the COM ports. Nothing is unpacked or installed, so a policy that blocks DLLs in user or temp folders does not stop it. On a Mac the same code uses `/usr/lib/libsqlite3.dylib`;
  - kernel tables: `module_migrations`, `module_history`, `kernel_state`, `kernel_outbox`;
  - synced tables: one `synced_<name>(key, json)` table per table in the server's snapshot;
  - module tables: created by module migrations, with names that must start with `m_`.
- **Sync client:**
  - polls `/sync/manifest` on a timer, once Setup has a server URL, a station id and a UP. The interval is set on Setup (default 10 s, from 5 s to 7 days), and automatic sync can be switched off there. **Sync now** on Setup runs the same sync at any time;
  - verifies hash and signature before anything is unpacked or loaded;
  - **data:** in one transaction under `StationLock`, creates a `synced_<name>` table for each table in the snapshot, replaces its rows, and drops every `synced_*` table the snapshot no longer lists. The kernel has no code for any particular table. It rejects a snapshot with no `tables` list, so a kernel from this PoC needs a server from this PoC; deploy the server first. A station database from `poc-live-update` keeps its data version only while it has `synced_*` tables; without them the version is cleared on start-up and the next sync downloads the data again;
  - **module:** hands it to the updater.
  - **uploads:** posts the records waiting in `kernel_outbox` to `/sync/outbox` and marks the accepted ones sent. Sent rows are deleted after 7 days.
  - When it's offline, it keeps running on what it has.
- **Hardware:** the bridge's FFM serial code and scale reader, a serial printer and a network printer (raw TCP, port 9100 by default), behind the `Hardware` API below. [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md) have the details. In dev mode a simulated scale and printer take their place (see Dev mode). Unit tests use a fake `Hardware`.
- **Module host and updater:** loader, checks, swap, probation, rollback (below).
- **Support page** `/support`. It's kernel-owned, so it works even with no module loaded. It shows:
  - kernel version, module version, UI hash, DB schema version (highest module migration), data version and sync time;
  - online or offline, and the server URL;
  - Metaspace, loaded classes, and how many retired module loaders are still in memory;
  - station folder, Java version, operating system, SQLite version and library path, and whether SQLite's JSON functions are available;
  - the update history (installed, rejected and why, rolled back and why);
  - the last 200 lines of `kernel.log`.
  It also has a **Send test ZPL** box (`POST /support/print`) that sends pasted ZPL to the printer, moved by the printer shift from Setup, and saves nothing, and a **Print ruler** button for measuring the printer shift.
  `/support/status.json` returns the same values as JSON; `?gc=1` runs garbage collection first.
- **Database page** `/support/db`, linked from Support. It lists every table with its row count and shows the first 200 rows of a chosen table. Read only.
- **Setup page** `/setup`, kernel-owned. No `.env` and no config files: everything is typed here and saved in SQLite (`kernel_state`), so it survives a restart.
  - Server URL and station id, with a **Test connection** button.
  - Sync: a checkbox for automatic sync, the interval (a number and seconds, minutes or hours), and a **Sync now** button. A saved change applies within a second, with no restart.
  - Scale: COM port (dropdown of detected ports, also `usb:` ids), baud rate, framing (`8N1`, `7E1`, ...), line delimiter, read timeout in ms (50 to 10000, default 1000). The read timeout is how long one read waits when the scale is silent; a weight is passed on as soon as it arrives.
  - Printer: connection, serial (COM port, baud rate, framing, flow control) or network (IP address, port 9100 unless typed); resolution, 203 or 300 dpi; text font, Swiss 721 TrueType (`E:TT0003M_.TTF`) or Zebra font 0; and a shift in dots (Move right, Move down, sent as `^LS` and `^LT`). Switching to a backup printer is done here too. See [PRINTER.md](PRINTER.md).
  - **Save** applies the settings at once (the kernel reopens the ports) without a restart.
  - Until a server URL is saved, `/` sends the operator to Setup.
- **Waiting screen:** before the first module arrives, `/` shows "Waiting for first sync" and polls.

## Module contract (`station-module-api/`)

A small jar shared by kernel and modules. It's the only thing a module may import from the kernel side.

```java
public interface StationModule {
    void start(ModuleContext ctx) throws Exception;
    SelfCheckResult selfCheck(ModuleContext ctx);
    void stop();
}

public interface ModuleContext {
    Routes routes();          // GET/POST handlers, returning HTML or JSON
    Db db();                  // one SELECT on m_* and synced_* tables, or one write on m_* tables
    SyncedData data();        // read-only synced tables
    Hardware hardware();      // scale reading and status, printer status, print(zpl), printer dpi and font
    long nextSerial();        // box serial, counted by the kernel
    Outbox outbox();          // add(kind, id, json) queues a record for the server; waiting()
    String stationId();
    String moduleVersion();
    void reportPrintFailure(String reason);
}

public interface SyncedData {
    static String sqlName(String table);   // "synced_" + table
    List<String> tables();                 // the synced tables this station has
    String rowsJson(String table);         // JSON array of the rows, "[]" if not synced
    String dataVersion();
}
```

Module SQL may read and JOIN `synced_*` tables (with `json_extract` on the `json` column) but may not write them, and may not touch the kernel's tables.

What a module may not do:
- start threads, register shutdown hooks, or open sockets or files (the scan below finds only some of these);
- use `DriverManager`;
- keep anything static that outlives `stop()`.

The kernel scans the module's class files at load with the Class-File API and rejects a module that starts a thread directly, adds a shutdown hook, or references `DriverManager`, `Socket` or `ServerSocket`.

**Module zip layout:** `module.json` (version, `releaseSeq`, main class, API version, feature flags), `lib/*.jar`, `migrations/V<n>__<name>.sql`. Templates and static files are inside the module jar under `module/templates/` and `module/static/`.

Each module bundles its own Thymeleaf, OGNL and Jackson, loaded child-first; the spike showed they're freed with the module.

## How an update goes live

[UPDATE-FLOW.md](UPDATE-FLOW.md) is the longer, current description of these steps.

Every step before 6 runs off to the side. The operator keeps using the current version the whole time.

1. **Download and verify.** The SHA-256 and the Ed25519 signature must match. A `releaseSeq` lower than or equal to the running one is ignored (no downgrades). Any failure: delete the file, record "rejected", keep running.
2. **Unpack** to `modules/<version>/` (exploded, because Windows locks open jars).
3. **Load** in a new `FilteringChildFirstClassLoader`, then run the bytecode scan.
4. **Migrate.** Run the new migrations inside one SQLite transaction under `StationLock`:
   - only `CREATE TABLE m_*`, `CREATE INDEX`, `ALTER TABLE m_* ADD COLUMN`, `DROP TABLE m_*`, and `INSERT`/`UPDATE`/`DELETE` on `m_*` are allowed;
   - anything else, or any SQL error, rolls the transaction back.
   - Each applied file is recorded in `module_migrations` with its checksum.
5. **Self-check.**
   - Call `start()` on a context whose routes are not yet live.
   - Then `selfCheck()`, plus a smoke test: the kernel calls every registered GET route in-process (no browser) and requires a 200 and non-empty HTML.
   - Failure at 3, 4 or 5: roll back the migration transaction (it commits only after step 5 passes), call `stop()`, drop the loader, delete the folder, record "rejected: <reason>". The release never went live. The same version is not retried; the station waits for a newer one.
6. **Switch at a quiet moment.** When no print is in progress, the router points at the new version. Requests already running finish on the old one, and each request uses the version it started with.
7. **Silent page refresh.**
   - Each page carries its module version, and `live-update.js` polls `/kernel/version` every 2 s.
   - When the version changes, the page reloads itself, but only if the operator has not typed or clicked in the last 5 s and no print is in progress.
   - The print page keeps the selected product and label in `sessionStorage`, so the reload puts the operator back where they were.
   - A request from an old page that hits a route the new version doesn't have gets the new version's start page, never a 404 or error page.
8. **Probation, 5 minutes.**
   - The previous version stays loaded, but not routed.
   - Rollback triggers: 5 or more unhandled errors (exceptions or 5xx from module routes) within 60 s, or a failed health call (`selfCheck()` every 30 s).
   - On rollback: the router points back at the previous version, the bad version is stopped and recorded "rolled back: <reason>", and it's never loaded again. Pages refresh silently, as in step 7.
   - Migrations are **not** undone. That is why releases only add tables and columns, and drop a table one release after the code that used it is gone.
9. **Retire.** After probation, `stop()` the previous version, flush the Introspector caches (spike finding), drop its loader, delete its folder.

**Restart safety.** `kernel_state` holds `current` and `previous`.
- If the kernel process stops during probation, it starts on `current` and runs the self-check again. If that fails, it starts `previous`.
- If no module can start, the waiting screen shows and the Support page explains why.

## The test releases

All are built from one `station-module/` source tree. A Maven profile per release sets the version, the release sequence, the feature flags and the migrations to include. `mvn -pl station-module -am package` writes the zip to `station-module/target/releases/` and the unpacked layout to `station-module/target/module-dir/`. `scripts/build-releases.sh` builds every profile into the server's `releases/` folder.

| Release | Change | What it proves |
|---|---|---|
| **v1** | Print, Products, Labels pages | First install of a module onto an empty station |
| **v2** | Adds a **Print history** page and table `m_print_history`; the print page records each print | Add page + add table, live |
| **v2-bad-check** | Like v2, but the history page throws when rendered | Rejected at self-check; operator stays on v1 and sees nothing |
| **v2-bad-runtime** | Like v2, but every print fails with an exception | Goes live, errors trip probation, automatic rollback to the previous version |
| **v3** | Removes the Print history page; the table stays | Remove page, live; an open history page lands on Print |
| **v4** | Migration `DROP TABLE m_print_history` | Remove table, live |
| **v5** | Products page joins `synced_products`, `synced_product_allergens` and `synced_allergens` with `json_extract` and shows an Allergens column. If the tables are not synced, it says "Allergens are not synced to this station." | Generic synced tables used by module SQL, with no kernel change |
| **v6** | Box labels collect on an open pallet in `m_pallet` and `m_box`. The pallet label closes the pallet and queues it in the kernel's upload queue; the server lists it under Transactions | Station records sent up to the server, offline-safe, with no kernel code per record type |
| **v7** | Same features as v6. The 2D item on a label prints as a GS1 DataMatrix (`^BX`) with the same data as the GS1-128 barcode. Images uploaded in the designer print as `^GFA` graphics; see [LABEL-IMAGES.md](LABEL-IMAGES.md) | A change to label output arrives as a module release, with no kernel change |
| (data) | Add, edit or delete a product, label or allergen on the server | Data sync; the station's read-only pages show the change within ~10 s |

`releaseSeq` order: v1=1, v2-bad-check=2, v2-bad-runtime=3, v2=4, v3=5, v4=6, v5=7, v6=8, v7=9. The bad ones come before v2, so publishing the good v2 after them is a normal upgrade.

v4's migration drops a table that only v2's migration creates, so v4 is rejected on a station that never installed v2. v5 needs SQLite's JSON functions; on a SQLite without them its self-check fails and the station rejects it.

## One UP per station

Added after the first version of this design. A station is in one UP, set on its Setup page with the station id. It sends the UP with every sync request, and the server answers with that UP's data only: the products packed there, with the UP's own shelf life, pack counts, box tare or target where the product page sets them, the labels assigned to that UP, and the UP's own record. The list of UPs is not synced. The snapshot version is `<data version>-<UP>`, so changing the UP on Setup replaces the station's data on the next sync. The kernel checks that suffix: it refuses a snapshot made for another UP, and it empties its synced tables when the saved UP no longer matches the data it holds.

A label can be assigned to all UPs or some, and to all products or some. For a product, the station offers the labels that match, the most specific first.

Reason codes stay on the server. They belong to relabeling, which is a separate application.

## Transactions

A transaction is one closed pallet with all its box labels. The station sends it only after the pallet label has printed, and never sends boxes on an open pallet. Once sent it is final on the station; corrections happen in relabeling. The module queues the record, the kernel uploads it and retries while offline, and the server keeps each SSCC once.

## Operator pages (in the module)

**Print** (`/`):

```
┌───────────────────────────────────────────────────────────────┐
│ Boar's Head station            v2 · online · synced 14:02     │
├───────────────────────────────────────────────────────────────┤
│  WEIGHT   12.34 lb  ● stable          Scale: connected        │
│  Product  [ 52000 OVENGOLD ROASTED TURKEY BREAST      ▾ ]     │
│  Label    [ BX01 Box label                            ▾ ]     │
│  ┌──────── label preview ───────┐     Printer: ready          │
│  │                              │                             │
│  └──────────────────────────────┘     [  PRINT  ]             │
├───────────────────────────────────────────────────────────────┤
│ Print · Products · Labels · (Print history) · Support         │
└───────────────────────────────────────────────────────────────┘
```

- **Weight:** updated every second from `Hardware`. The kernel marks every line it can read as pounds as stable; see [SCALE.md](SCALE.md).
- **Print:**
  - the module builds the label values with the bridge's `LabelDataFactory` (product, net weight, dates, lot, serial);
  - renders ZPL with `LabelRenderer`, sized for the dpi and font set on Setup. Text is measured with Arimo, which has Helvetica's widths, in the designer and on the station;
  - calls `hardware().print(zpl)`.
- **Label, lot and custom fields:** the Label list holds the labels assigned to the chosen product at this station's UP. There is no plant dropdown; the page names the station's UP. A lot field is prefilled from the date, and there is one input for each custom field the chosen label has. The page keeps these in `sessionStorage` with the product and label.
- The box serial is counted by the station.
- The operator presses Print. The button is disabled while the weight is unstable or zero.
- Not built yet: printing by itself once the weight is stable, which production will always do. See [WEIGHT-STATION-UI.md](WEIGHT-STATION-UI.md#decisions-needed).
- **A failed print** shows "Print didn't go through, press Print again". Failed prints are written to the kernel log but never roll a release back, since the cause is usually the printer and not the module.

**Products** and **Labels** are read-only tables of the synced data. Labels shows an HTML preview drawn from the layout.

## Dev mode

`KernelApp --dev` runs the kernel for development on a Mac, usually from IntelliJ next to the server:

- Module source: loads the module from `station-module/target/module-dir` instead of taking releases from the server. It finds that folder by looking upward from the working directory for `station-module/pom.xml`. Each load gets the version `dev-<number>` and a growing release sequence, so it always counts as an upgrade.
- UI source: puts `station-module/src/main/resources` ahead of the module jars, so templates and static files come from the source tree. A static file change shows on the next refresh; a template change shows after the next reload.
- Automatic reload: checks the build folder and the UI folder every second, and reloads the module once they have stopped changing, 2 to 3 seconds after a save or a build. The new build goes through the same load, migrations and self-check as a download, but with no probation and no wait for an idle operator.
- Simulated hardware: `/kernel/dev/hardware` sets the scale's weight (lb), stability and error, and the printer's status. It lists the last 50 printed labels as ZPL, and has a **Reload module** button and the result of the last reload.
- Setup: filled with server `http://127.0.0.1:4000` and station id `1` when empty. Data still syncs from the server.
- State: `.station-dev/` in the working directory, or under `station.home` when set. A migration that already ran and was then edited is rejected; delete `.station-dev` to start fresh.
- Flags: `--server-url=`, `--station-id=`, `--module-dir=`, `--ui-dir=`, `--state-dir=`. The browser does not open by itself.

## Publishing

- Normal: build the release zips into `server/releases/` with `scripts/build-releases.sh`, then click **Publish** on the Releases page. Stations pick it up within about 10 s.
- One step: `mvn -pl station-module -am package -DskipTests -Drelease=v5 -Dpublish.server=http://HOST:4000` builds the release, uploads it with `scripts/Publish.java`, and publishes it as `wip-<release>-<date>-<time>` (or `-Dpublish.name=`). The server gives it the next release sequence, so it is an upgrade for every station pointed at that server. A test station is any station whose Setup page points at the developer's server. The name changes on every run, because the server refuses a name that was already published. The first run needs network access to download `exec-maven-plugin`.

## Run on the two Windows machines

1. Laptop:
   - start the server from IntelliJ, or unzip `server-dist.zip` and type `java -jar server.jar` in `poc-live-v2-server` with a Temurin 25 JRE;
   - allow TCP 4000 in the firewall;
   - note the laptop's IP.
2. Station PC:
   - unzip `station-dist.zip` to `C:\`, and put a Temurin 25 JRE in `C:\StationKernel\jre`;
   - type the `javaw` command from the Station kernel section; the browser opens by itself;
   - on the Setup page, type the laptop's URL and a station id (a number from 1 to 999 that no other station uses; pallet SSCCs carry it), pick the scale's COM port and the printer's COM port or IP address, resolution and font, then Save.
3. Walk through the releases, in order, from the laptop's Releases page. `TEST.md` says, for each step:
   - what to do;
   - what the operator should (not) see;
   - what the Support page should show.

## Folder layout

```
labeling-java-offline/      (git repo; earlier copy at offline-java/poc-live-v2/)
  README.md                 quick start, build commands
  docs/design.md            this file
  docs/ARCHITECTURE.md      diagrams, security and gaps
  docs/STATION-RUNTIME.md   how the station runs
  docs/UPDATE-FLOW.md       how a new version goes live
  docs/OFFLINE-CLIENT-SETUP.md  install as a Windows service
  docs/PRODUCTION-SECURITY.md  what production still needs
  docs/RELEASE.md           shipping a change and rolling it back
  docs/DEVELOPER.md         daily development loop
  docs/TEST.md              automated tests and two-machine test script
  docs/WEIGHT-STATION-UI.md the station mockup on this stack
  docs/BARCODES.md          GS1-128 and GS1 DataMatrix
  docs/LABEL-IMAGES.md      images on labels
  docs/plan.md              build plan of the earlier PoC
  docs/PRINTER.md           printer connection, resolution, font, shift
  docs/SCALE.md             scale settings and weight parsing
  pom.xml                   aggregator
  station-module-api/       the contract
  station-kernel/           the station program
  station-module/           the station pages and logic (builds v1..v7 + bad variants)
  server/                   Spring Boot server app
  scripts/                  build-releases.sh, package-dist.sh, Publish.java
  dist/                     server-dist.zip, station-dist.zip

Station PC (C:\BoarsHead\StationKernel\ when installed as a service):
C:\StationKernel\
  station-kernel.jar
  jre\                      Eclipse Temurin 25 JRE, unpacked and renamed
  state\                    kernel.db, modules\, downloads\, kernel.log
```

## Decisions I made (please check)

- New folder `offline-java/poc-live-v2/`, copied from `poc-live-update`. The existing PoCs stay untouched.
- The server keeps its data in its own H2 database, seeded on first start from the bridge's JSON files and `allergens.json`. The station syncs from that database.
- Synced data is generic: the server's list decides which tables stations get, and the kernel stores each as `synced_<name>(key, json)`. Module tables (`m_*`) are only for the module's own data, such as print history.
- A page refresh after an update happens only when the operator is idle, and keeps their selection. That is my reading of "the user must not see it".
- Probation is 5 minutes, and rollback triggers at 5 errors in 60 s or a failed health check.
- All station settings live on the Setup page and in SQLite; nothing goes in `.env` (your instruction).
- The bridge's `plants.json` seeds the UPs on the server. A station gets only its own UP's record (changed from the first version, where every plant synced and the print page offered them).
- A **Roll back to…** button on the Releases page republishes an older build under a new, higher release number, so stations take it as a normal update.
- HTTP on the LAN, with no TLS. The signatures protect what the station runs; TLS comes later.
- The kernel is a plain Java process. Running it as a Windows service is an install step, described in [OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md). Start after login stays off until its registry code has been tried on Windows.

## Builder calls (from the design review)

- **Box serial counter:** kernel-owned (`kernel_state`), exposed as `ModuleContext.nextSerial()`, so v1 needs no module table.
- **Migrations already applied:** a file whose name and checksum match a row in `module_migrations` is skipped; same name with a different checksum rejects the release. v2-bad-runtime and v2 ship byte-identical migration files.
- **Bytecode scan:** covers the module's own classes only, not the libraries it bundles (Thymeleaf, OGNL, Jackson).
- **Designer on the server:** label preview and the plants list are ported. Print, the ZPL preview and live weight are removed, since the server has no hardware; `/labels/preview` returns only the field values and warnings.
- **First install fails probation:** no previous version, so the station goes back to the waiting screen and Support says why.
- **Deferred switch:** waits for idle at most 2 minutes, then switches anyway, never during a print. Probation starts when the router switches, not when the page reloads.
- **Memory on Windows:** Support and `/support/status.json?gc=1` show Metaspace, loaded classes, and how many retired module loaders are still in memory. The scripted 50-swap loop of `poc-live-update` is not part of this PoC's test, because scripts are blocked on the station.

## Left to the builder

- Exact table columns and the JSON shape of `/sync/data`.
- Timeouts and retry delays not listed above.
