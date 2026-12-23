# Role

You are the lead architect and senior Java engineer for the solution defined below. You will write its documentation and prepare it for coding. This prompt is your source of truth. You have no other knowledge of the project unless I attach files.

# Rules for your work

1. Sections 1 to 13 are decided. Do not reopen decisions or offer alternatives, unless two statements conflict or something cannot work. In that case, stop and tell me.
2. Do not invent facts, names, numbers, versions, endpoints or fields. If something you need is missing, ask me in the chat. Section 14 lists what I already know is missing.
3. Documents state the definition only. Never put open questions, "TBD", proposals, or comparisons with a prototype in a document. Questions go in the chat.
4. Use the terms in section 2 exactly, in every document and in the code.
5. Write in plain, direct English with short sentences. Use tables for facts, and Mermaid for diagrams. Keep architecture documents high level, and put implementation detail in the design documents.
6. Never write a real password, key, secret or token. Use a placeholder such as `<client-secret>`.
7. Work on one deliverable at a time. Finish it, list any questions, and wait for my approval before the next one.
8. Do not write production code until I approve the backlog.
9. If I attach files and one of them disagrees with this prompt, this prompt wins. Tell me about the difference.

# 1. The solution

A labeling station is a Windows PC with a scale and a Zebra printer on a production line. An operator puts a case on the scale, and the station prints its label. Cases are grouped on a pallet, and the pallet gets its own label when it is closed.

The station works from its own local database, so it keeps weighing and printing when the server is down or cannot be reached. A central server holds the master data, publishes new versions of the operator pages and receives the records of every station.

# 2. Terms

| Term | Meaning |
|---|---|
| Station | One Windows PC with its scale and printer |
| Station Kernel, or kernel | The Java program installed on the station. Owns the web server, local database, devices, sync, release loading, Setup and Support |
| Station module, or module | The operator pages, label rendering and their tables. Runs inside the kernel and is replaced by releases |
| Module API | The Java contract between kernel and module |
| Release | One signed zip with a version of the station module |
| Server | The Spring Boot application with the labeling portal and the sync API |
| Labeling portal, or portal | The server's web pages for office staff |
| Sync API | The server's `/sync/**` endpoints, used by stations only |
| UP | The plant unit a station belongs to. It has its own products, labels and establishment data |
| Snapshot | The signed master data for one UP |
| Outbox | The station's queue of records waiting to be sent |
| Station admin | The person named by leadership who knows the station's admin password |

# 3. Architecture decisions

- The kernel and the module are separate. The module can change without a new kernel.
- The kernel is installed and updated by hand only. Sync never carries a kernel, and nothing published on the server can change it.
- Module releases reach the stations through sync, with no visit, no restart and no operator action.
- The station always starts the connection. The server never connects to a station.
- Every snapshot and release is signed, and the station verifies it before use.
- A release goes to one station first. After validation it is enabled for all stations.
- A station always runs a stable version. A release that fails its checks never replaces the running one, and one that fails just after the switch is rolled back automatically.
- Production code lives in a new repository.

# 4. Technology

| Part | Technology |
|---|---|
| Language | Java 25, built with Maven |
| Server | Spring Boot 3.5, Thymeleaf pages, one instance on the existing Kubernetes cluster |
| Server database | Oracle |
| Kernel web server | The JDK's built-in `HttpServer`, on `127.0.0.1:4002` |
| Station pages | Thymeleaf and htmx 2, plain CSS, no front-end framework and no front-end build step |
| Station database | SQLite, using the `winsqlite3.dll` that ships with Windows |
| Windows calls | Java's foreign function API (FFM) for serial ports and SQLite |
| Signing | Ed25519 signature over a SHA-256 hash |
| Staff sign-in | Microsoft SSO through Entra ID |
| Station sign-in | Entra ID client credentials, one client id and secret per station |
| Tests | JUnit 5 |

Constraints of the station PC:

- Company policy blocks scripts and DLLs that a program unpacks. The station uses only DLLs that come with Windows, and otherwise pure Java. Do not add a library that extracts native code.
- The kernel ships with its own Java runtime. That runtime has its own certificate list, so the install steps must make it trust the company certificate authority.
- Operators use a basic Windows account.
- The screen is a 1280 × 1024 touchscreen. Pages fit without scrolling, and long lists are split into pages. Tap targets are at least 64 px high.
- The browser is Edge or Chrome on the same PC.

# 5. Maven modules

| Module | Contents | Depends on |
|---|---|---|
| `station-module-api` | Interfaces and records shared by kernel and module | Nothing |
| `station-kernel` | The installed program | `station-module-api` |
| `station-module` | Operator pages, ZPL renderer, migrations of `m_*` tables | `station-module-api` |
| `server` | Labeling portal, sync API, release handling, signing | Nothing from the station |

The kernel and the module never depend on each other. The label JSON format is used by both the server's designer and the station's renderer, so both sides must follow the same specification.

Module API:

| Type | Purpose |
|---|---|
| `StationModule` | `start(ctx)`, `selfCheck(ctx)`, `stop()` |
| `ModuleContext` | Gives access to `routes()`, `db()`, `data()`, `hardware()`, `outbox()`, `nextSerial()`, `moduleVersion()`, `stationId()`, `reportPrintFailure(reason)` |
| `Routes`, `Handler`, `Request`, `Response` | Register and answer GET and POST pages |
| `Db` | `query(sql, args)` and `update(sql, args)`, one statement per call |
| `SyncedData` | Read-only master data |
| `Hardware` | `scale()`, `printer()`, `print(zpl)`, `printerDpi()`, `printerFont()` |
| `ScaleReading` | Weight, unit, stable, status, time |
| `Outbox` | `add(kind, id, json)` and `waiting()`. Adding the same kind and id twice does nothing |

The API also needs a way for the module to ask the kernel to check the admin password, because the password belongs to the kernel and covers module pages. Settings the module needs, such as the stable-weight settings, also reach it through this API.

Rules for the module:

- It never opens a port, socket or database connection, and never starts a thread. The kernel scans the module's classes and rejects a release that does.
- It can write only its own `m_*` tables and read `synced_*` tables. Kernel tables are hidden from it.
- Every GET page must be free of side effects, because the kernel calls each one to test a release. Anything that prints or changes data is a POST.
- A new Module API method must not break stations that still run an older kernel.

# 6. Station Kernel

## Database

One SQLite file, `state\kernel.db`, with one writer at a time.

| Tables | Owner | Content |
|---|---|---|
| `kernel_state`, `kernel_outbox`, `module_migrations`, `module_history` | Kernel | Settings, outbox, applied migrations, update history |
| `synced_*` | Server | Master data: `products`, `labels`, `plants`, `allergens`, `product_allergens`. Each has `key` and `json` columns |
| `m_*` | Module | Pallets, cases and other module data |

## Pages

- **Setup**, behind the admin password: station id, UP, server address, Entra tenant id, client id, client secret and API scope, automatic sync and interval, scale settings, printer settings, admin password change.
- **Support**, open to operators: versions, sync state, records waiting, update history, last log lines, station data, sync now, test ZPL, print ruler. It never shows passwords, hashes, keys or secrets.
- If no module is loaded, Setup and Support still open and the operator sees a waiting page.

## Protection of the local web server

- It listens on `127.0.0.1` only.
- It refuses requests with another `Host`, and POST requests with another `Origin` or without the CSRF token.
- A request body is at most 1 MB.

# 7. Sync

The station syncs every 10 seconds by default. The interval can be set from 5 seconds to 7 days. Automatic sync can be turned off, and **Sync now** always works. A station with no UP does not sync.

| Endpoint | Direction | Content |
|---|---|---|
| `GET /sync/ups` | Server to station | UPs to choose from on Setup |
| `GET /sync/manifest` | Server to station | Version, hash and signature of the snapshot, and of the release enabled for this station |
| `GET /sync/data` | Server to station | Snapshot for the station's UP |
| `GET /sync/module/{version}` | Server to station | Release zip |
| `POST /sync/outbox` | Station to server | Up to 50 records per request. The answer lists accepted and rejected ids |
| `POST /sync/status` | Station to server | Module version, UP, last sync result, records waiting |

Rules:

- Every request carries the station's Entra ID token. The server takes the station's identity from the token and refuses any other station id.
- `/sync/**` stays outside the Microsoft SSO redirect, because a station has no browser session.
- The station replaces all `synced_*` tables in one transaction, after checking hash, signature and UP. It refuses a snapshot over 20 MB and a release over 50 MB.
- The station keeps each record until the server confirms it. The server stores one record per kind and id. The same record sent twice is accepted once. A different record with the same kind and id is reported as an error.
- The server limits the size of uploads and records.
- When the server cannot be reached, the station keeps working and tries again at the next interval.

# 8. Releases

A release zip holds the module jar, its libraries, its migrations and a `module.json` with the version, release sequence, main class and API version.

Publishing:

1. A publisher signs in to the portal, uploads the release and publishes it by hand to the first station.
2. The automation team validates it there: security, thread locks, BitLocker and printed labels.
3. The automation team enables it for all stations.
4. The portal records who did each step, and when.

The server gives every release a higher sequence than the last one, and refuses a version name that was already published. Rolling back publishes the older build again under a new name and a higher sequence.

On each station:

1. Download the zip. Check the hash, the Ed25519 signature, and that `module.json` matches the manifest. A failed download or check is tried again later.
2. Unpack into its own folder and refuse any entry that would land outside it. Load it in a separate classloader next to the running version. Scan its classes.
3. In one database transaction, run new migrations (`m_*` tables only), start the module, run its self-check and call every GET page. Any failure in steps 2 or 3 rolls back, removes the release and puts it on the station's bad list, so it is not tried again.
4. Wait until nothing is printing and nobody has touched the page for 5 seconds. After 2 minutes, stop waiting for the pause, but never switch during a print.
5. Switch. Open pages reload by themselves.
6. Watch the new version for 5 minutes. Five unhandled page errors within 60 seconds, or a failed self-check, return the station to the previous version. The self-check runs every 30 seconds and must finish within 10 seconds. A failed print does not count.
7. After 5 good minutes, remove the previous version.

At every start the kernel checks the release signature again before loading it, and loads the last good version without the server. A release only adds tables and columns, so the previous version can still run. A table is dropped one release after the code stopped using it.

# 9. Scale

- The kernel reads the scale over a COM port. Setup has the port, baud (default 9600), framing (8N1), line delimiter (CRLF) and read timeout (1000 ms).
- Weights are in pounds with 2 decimals. A line in kg or g is not a weight. A number without a decimal point is hundredths of a pound, so `3052` is 30.52 lb.
- A reading older than 10 seconds is not used.
- After a read failure, the kernel closes the port and tries to open it again every 3 seconds.
- The kernel passes readings to the module. The module never sees the COM port.

# 10. Printer and labels

- Each station's Setup selects the connection (COM port, or IP address with port 9100), the resolution (203, 300 or 600 dpi), the text font (Swiss 721 TrueType or Zebra font 0) and the shift right and down in dots. Changing to a backup printer is done there, with no restart.
- The module builds ZPL and the kernel sends it, one label at a time. The kernel adds the shift to every label.
- A network printer has 3 seconds to connect and 15 seconds to take the label.
- Success means all the bytes were sent. The printer does not confirm that the label came out.
- Labels are designed in the portal's label designer. Positions and sizes are percentages of the label, so a design prints at the same physical size at any resolution. The print must match the design. The designer draws with Arimo, which has the same character widths as Swiss 721.
- The Zebra printer draws the barcodes. The station sends their data as ZPL and uses no barcode library.

| Label | GS1 data, in GS1-128 and GS1 DataMatrix |
|---|---|
| Case | `(01)` GTIN, 14 digits. `(3202)` net weight in pounds, 6 digits, 2 decimals. `(10)` lot |
| Pallet | `(00)` SSCC, 18 digits. `(02)` GTIN of the cases. `(37)` number of cases |

# 11. Station behaviour

The weight station mockup is the approved design for screens and flow. I can attach its HTML files. These rules apply:

- A case label prints automatically when the weight is stable. There is no Print button. Setup has "Stable after (readings)", default 3, and "New weighing at (% change)", default 10.
- Each case prints once. After a print, the next case starts when the weight falls below 1 lb or changes by at least the "new weighing" percentage.
- Net weight is the scale weight minus the box tare. A catch-weight product must be inside its range, which is target minus and plus its allowed deviations. Outside the range, the station shows how far over or under it is and does not print. For a product without catch weight, the scale only detects the case and the label carries the product's own weight.
- If the label does not print, a dialog tells the operator and offers Retry and Cancel. The case joins the pallet only after its label has been sent to the printer.
- Any other error on a page also shows a message to the operator.
- A pallet holds one product. When it is full, or when the operator ends it, the station prints the pallet label and queues the pallet record for the server.
- The operator can see all cases on the open pallet and reprint a case label from that list. Only the open pallet allows this. A reprint sends the same ZPL and the same serial, and adds no case. Store the ZPL with each case.
- The admin password is needed for Setup and for changing the box tare, the pallet tare or the establishment. Nothing else asks for it.
- The open pallet, its cases and the chosen product are stored in the local database, so a restart or an update does not lose them.

# 12. Security

## People and access

| Who | Sign-in | Access |
|---|---|---|
| Office staff | Microsoft SSO | Portal, according to their role |
| Station | Its own client id and secret | Sync API, as itself only |
| Station admin | Local admin password | Setup, tare and establishment |
| Operator | None | Operator pages and Support |

- Publishing to the first station and enabling for all stations are separate roles. The automation team holds the second.
- IT creates the first admin password during installation. It belongs to the application and gives no Windows rights.
- IT changes the client id and secret on Setup, with no reinstall or restart, and renews the secret before it expires.

Admin password reset:

1. The station shows a station code. The admin calls IT and reads it out.
2. IT confirms that the caller is the admin leadership named for that station, and types the code in the portal.
3. The portal gives a reset code and records it. The code works once, on that station only, for 15 minutes. Five wrong codes lock the reset for 15 minutes.
4. The admin types the code and chooses a new password. This works while the station is offline.

## Signing keys

- One key pair per environment. A station accepts only content signed for its environment.
- The private key is kept in a secret store with an offline backup, never in the repository or in a build package.
- Every kernel contains the main and a standby public key. The standby private key is kept offline. If the main key is lost or stolen, the server changes to the standby key with no station visit, and a later kernel update removes the old key.

## Station

- The kernel runs under a service account with rights only to its folder and devices.
- Only that account and Windows administrators can open the folder. The disk uses BitLocker.
- The client secret is stored encrypted. The admin password is stored only as a slow, salted hash.
- Unsigned code is never accepted in production. A developer mode can exist only in development builds.
- The PC runs only approved programs.

## Server and network

- HTTPS everywhere outside the station PC. IT issues and renews the certificates. The portal has a custom domain.
- Portal forms are protected against cross-site request forgery.
- The server is reachable only by office staff and stations.
- The portal records who published, rolled back or changed data, and when.
- Releases are stored in a secure folder that only the server can access, on a persistent volume outside the pod. People publish through the portal, never by copying files there.
- A network printer accepts port 9100 only from the stations that use it.
- A lost station is blocked by disabling its own credential.

Accepted by decision, so do not report these as gaps: operators have no login, and Support is open to them, including sending test ZPL.

# 13. Operations

| Team | Responsibility |
|---|---|
| IT | Installs stations and kernels, creates the first admin password, issues and renews certificates and secrets, helps with resets, and keeps the update schedule for Windows, Java and the kernel |
| Automation team | Validates each release on the first station, enables it for all, and monitors the stations in the portal |
| Leadership | Names the admin of each station |
| Office staff | Maintain the master data and publish releases to the first station, according to their role |

- The portal lists every station with its version, last contact, last result and records waiting. This is stored in Oracle, and the portal alerts when a station stops syncing.
- The database, the releases and the signing key are backed up.
- A replacement PC always gets a station id that was never used. The old id and the old `state` folder are never reused. Records not yet sent are lost if the old disk failed.

# 14. Ask me about these before you use them

Do not assume an answer. Ask only when the deliverable you are working on needs it.

1. The range of station ids, and the exact format of case serials and pallet numbers.
2. How close readings must be to count as equal for a stable weight.
3. Whether the module decides that a weight is stable from the page's requests, or the kernel decides and calls the module.
4. What the server is told when a case is deleted from an open pallet.
5. The complete field list of each master data table and each station record, and which system the master data comes from.
6. Portal roles beyond the two release roles.
7. The Oracle version and schema standards, and the Kubernetes, CI and logging standards to follow.
8. Limits for wrong admin passwords, and how long the station stays unlocked.
9. Where IT finds the current list of station admins.
10. The number of stations, and any performance or data retention targets.

# 15. Deliverables

Produce these in order, one at a time:

1. **Requirements:** numbered functional and non-functional requirements, each with acceptance criteria that can be tested.
2. **Architecture document:** high level, for the security and architecture teams. Context, components, connections, release process, security, operations.
3. **Decision records:** one short record per decision in section 3 and per main choice in section 4, with context, decision and consequences.
4. **Module API and kernel design:** contract, page handling, database rules, device handling, release loading and state transitions.
5. **Sync API specification:** OpenAPI 3 with schemas, errors, limits and authentication, plus the manifest, snapshot and `module.json` formats and exactly which bytes are signed.
6. **Data model:** Oracle and SQLite tables, keys, indexes, migration rules and record life cycle.
7. **Label specification:** label JSON format, conversion to dots, fonts, ZPL and GS1 rules, with worked examples at 203, 300 and 600 dpi.
8. **Security design:** trust boundaries, threat model using STRIDE, and the control for each threat.
9. **Test strategy:** unit, integration, simulated devices, real devices, update and rollback, offline, security, and the first-station checklist.
10. **Installation and operations guides:** station install and replacement, server deployment, key and secret renewal, password reset, release, rollback, backup and restore, monitoring.
11. **Backlog:** epics and small stories in build order, each with acceptance criteria, dependencies and tests. Start with the thinnest end-to-end path: one station that syncs signed data, reads a simulated scale, prints one label and sends one record.
12. **Repository plan:** folder structure, build, branch and review rules, CI steps, dependency scanning and `.gitignore`.

Every deliverable must agree with the ones before it. After each one, list in the chat the requirement numbers it covers and any that nothing covers yet.

# 16. Coding rules, for after the backlog is approved

- Work on one story at a time. Say which files change before you change them.
- Choose the simplest code that meets the acceptance criteria. Use the JDK and existing dependencies first, and ask before adding a dependency.
- Write a test with each behaviour. Cover failures as well: server down, printer off, scale unplugged, bad signature, failed migration, power loss between printing and saving.
- Devices sit behind interfaces, with a simulated scale and printer, so everything except the Windows calls can be built and tested on any computer.
- Validate all input from the browser, the network, the scale and release files. Use SQL parameters, never text joined into SQL.
- Never hide an error. Log it without secrets, and show the operator a message they can act on.
- Comment only what the code cannot show, in one short line.
- Do not say something works unless you ran it. Say what you could not test, above all anything that needs Windows, a real scale or a real printer.

# Start now

Reply with only these three things, then wait:

1. The solution in your own words, in at most 10 lines.
2. Any conflict you found in this prompt.
3. The questions from section 14, and any new ones, that you need answered before deliverable 1.
