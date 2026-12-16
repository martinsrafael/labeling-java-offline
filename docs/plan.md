This is the build plan of the earlier PoC, `poc-live-update`, kept for history. For poc-live-v2, see [design.md](design.md) and [DEVELOPER.md](DEVELOPER.md).

# poc-live-update implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A server app (laptop) and a station kernel (PC with scale and Zebra) where the station prints with live weight and takes new pages, menu entries, tables and data from the server while it runs, rolling back bad releases by itself.

**Architecture:**
- The station is a small kernel: HTTP, SQLite, sync, COM hardware, Setup and Support pages, and a module host.
- The kernel runs one signed, hot-swapped module that holds the operator pages, their Java code and their SQL migrations.
- The server is Spring Boot with a SQLite database. Its pages edit products and labels, and it signs and serves data and module releases.

**Tech Stack:** Java 25, Maven multi-module, JDK `HttpServer`, sqlite-jdbc 3.50.3.0, Jackson 2.18.2, Thymeleaf 3.1.3 + htmx 2.0.4 (WebJar), Spring Boot 3.5.4 (server), JUnit 5.11.4.

**Spec:** [design.md](design.md). Read it before any task.

## Global constraints

- **Location:** everything lives under `offline-java/poc-live-update/`.
  - Code is **copied** from `poc-hardware-bridge-java`, `poc-offline-java/station-host-java`, `poc-offline-java/backend` and `poc-offline-java/spike`.
  - Those folders are never modified.
- **No git writes.** Never `git add`, commit or push. The "checkpoint" step at the end of each task means: run the tests and list the changed files.
- **No configuration files on the station.**
  - No `.env`.
  - Every station setting is typed on `/setup` and stored in SQLite `kernel_state`.
  - Hardware is real only: no simulated mode in the app. Tests use a fake `Hardware`.
- **Ports and binding:**
  - Station: `127.0.0.1:4002`.
  - Server: `0.0.0.0:4000`.
- **Signing:** Ed25519 over the 32-byte SHA-256 of the exact bytes served, with a Base64 signature and lowercase hex SHA-256, as in `poc-offline-java/backend`. Use the dev key pair from that backend.
- **Module rules:**
  - Module tables are named `m_*`.
  - Allowed migration statements: `CREATE TABLE m_*`, `CREATE INDEX`, `ALTER TABLE m_* ADD COLUMN`, `DROP TABLE m_*`, and `INSERT`/`UPDATE`/`DELETE` on `m_*`.
- **Probation and rollback:**
  - Probation lasts 5 minutes.
  - Rollback triggers: 5 unhandled errors in 60 s, or 2 failed prints, or a failed `selfCheck()` (run every 30 s).
  - An idle switch waits for 5 s with no input, caps the wait at 2 minutes, and never switches during a print.
- **Release order:** `releaseSeq` is v1=1, v2-bad-check=2, v2-bad-runtime=3, v2=4, v3=5, v4=6. Rolled-back and rejected versions are never loaded again.
- **Code comments:** default to none; at most one short line for a non-obvious why.

## Review focus

1. **Server unreachable when the station starts:** the station runs its last module and data, Support shows "offline since …", and the print page still works. *Test in Task 6.*
2. **COM port missing or busy when Setup is saved:** Setup shows the Windows error next to the field, the kernel keeps serving pages, and the scale retries every 3 s. *Test in Task 5.*
3. **Operator typing when an update arrives:** no reload while input is recent, the switch is deferred at most 2 minutes, and never mid-print. *Test in Task 8.*
4. **Kernel restarted during probation:** it starts `current` and re-runs the self-check; on failure it starts `previous`; with neither, the waiting screen shows. *Test in Task 8.*
5. **Selected product deleted on the server:** after the next sync, Print returns "That product is no longer available" and clears the selection, with no 500. *Test in Task 9.*

---

### Task 1: Build skeleton and module contract

**Files:**
- Create: `pom.xml` (aggregator: `station-module-api`, `station-kernel`, `station-module`, `server`)
- Create: `station-module-api/pom.xml`
- Create: `station-module-api/src/main/java/com/boarshead/live/api/*.java`
- Test: `station-module-api/src/test/java/com/boarshead/live/api/ResponseTest.java`

**Interfaces (Produces): package `com.boarshead.live.api`**
- `interface StationModule { void start(ModuleContext ctx) throws Exception; SelfCheckResult selfCheck(ModuleContext ctx); void stop(); }`
- `interface ModuleContext { Routes routes(); Db db(); SyncedData data(); Hardware hardware(); long nextSerial(); String moduleVersion(); void reportPrintFailure(String reason); }`
- `interface Routes { void get(String path, Handler h); void post(String path, Handler h); }` with exact paths; `"/"` is the start page.
- `interface Handler { Response handle(Request req) throws Exception; }`
- `record Request(String method, String path, Map<String,String> query, Map<String,String> form, Map<String,String> headers)`
- `record Response(int status, String contentType, byte[] body, Map<String,String> headers)`, with static factories `html(String)`, `json(String)`, `redirect(String)` and `status(int, String)`.
- `interface Db { List<Map<String,Object>> query(String sql, Object... args); int update(String sql, Object... args); }`
- `interface SyncedData { String productsJson(); String labelsJson(); String plantsJson(); String dataVersion(); }`. These are JSON arrays as synced, because the module parses them with its own Jackson.
- `interface Hardware { ScaleReading scale(); PrinterState printer(); void print(String zpl) throws IOException; }`
- `record ScaleReading(String weight, String unit, boolean stable, String status, Instant at)`. `status` is one of `connected`, `disconnected`, `error: <text>`.
- `record PrinterState(String status, String detail)`. `status` is one of `ready`, `busy`, `offline`, `error`.
- `record SelfCheckResult(boolean ok, String message)`

- [ ] **Step 1: Write `ResponseTest`.** It asserts that `Response.html("<p>")` has status 200, content type `text/html; charset=utf-8` and UTF-8 bytes, and that `redirect("/x")` has status 303 with header `Location: /x`.
- [ ] **Step 2: Run** `mvn -q -pl station-module-api test`. Expected: compile failure.
- [ ] **Step 3: Create the poms and the API types.** The API jar has no dependencies.
- [ ] **Step 4: Run** `mvn -q -pl station-module-api test`. Expected: PASS.
- [ ] **Step 5: Checkpoint.**

### Task 2: Server database and admin pages

**Files:**
- Create: `server/pom.xml` (Spring Boot 3.5.4, spring-boot-starter-web, thymeleaf, jdbc, sqlite-jdbc)
- Create: `server/src/main/java/com/boarshead/live/server/ServerApplication.java`
- Create: `.../server/data/Db.java`, `CatalogRepository.java`, `DataVersion.java`, `Seed.java`
- Create: `.../server/admin/ProductsController.java`, `LabelsController.java`, `PlantsController.java`
- Create: `.../server/labels/Zpl.java`, `LabelSpec.java`, `LabelDataFactory.java` and the related records, copied from the bridge. The server only builds label values for the designer preview; `LabelRenderer` lives in the station module.
- Create: `server/src/main/resources/templates/{layout,products,product-form,labels,plants}.html`, `static/designer.{html,js,css}` (from the bridge), `seed/products.json`, `seed/plants.json`, `seed/labels/*.json`
- Create: `server/src/main/resources/application.properties` (`server.port=4000`, `server.address=0.0.0.0`, `app.db=server-data.db`)
- Test: `server/src/test/java/com/boarshead/live/server/data/CatalogRepositoryTest.java`, `admin/ProductsControllerTest.java`

**Interfaces (Produces):**
- **Tables:**
  - `products(epn TEXT PRIMARY KEY, json TEXT NOT NULL)`
  - `labels(id TEXT PRIMARY KEY, json TEXT NOT NULL)`
  - `plants(code TEXT PRIMARY KEY, json TEXT NOT NULL)`
  - `meta(key TEXT PRIMARY KEY, value TEXT)`, which holds `data_version`, an integer as text.
- **`CatalogRepository`** (every write increments `data_version` in the same transaction):
  - `List<Product> products()`, `Optional<Product> product(String epn)`, `void saveProduct(Product)`, `void deleteProduct(String epn)`
  - the same set for `Label` (id) and for `Plant`, where plants are read and seed only
  - `long dataVersion()`
  - `String snapshotJson()`, which returns `{"version":"<n>","products":[...],"labels":[...],"plants":[...]}`
- `Seed.ifEmpty()` loads the seed files on first start.
- **Admin routes:**
  - `GET /admin/products`, `GET/POST /admin/products/new`, `GET/POST /admin/products/{epn}/edit`, `POST /admin/products/{epn}/delete`
  - `GET /admin/labels`, `POST /admin/labels/{id}/delete`, `GET /admin/labels/designer?id=` (the bridge's designer)
  - The designer's REST calls `/labels`, `/labels/{id}` (GET/PUT/DELETE), `/labels/preview` and `/plants` are served here.
  - The designer's print button and live weight are hidden.

- [ ] **Step 1: Write `CatalogRepositoryTest`** against a temp DB file:
  - `saveProduct_bumpsDataVersion`: the version goes from 1 to 2;
  - `deleteProduct_removesAndBumps`;
  - `snapshotJson_containsAllThreeLists`;
  - `seed_loadsBridgeFiles_once`: there are 2 or more products, and calling it a second time adds nothing.
- [ ] **Step 2: Write `ProductsControllerTest`** with MockMvc:
  - POST a new product, then the list shows its EPN;
  - POST with a blank EPN returns 200 with the error text "EPN is required".
- [ ] **Step 3: Run** `mvn -q -pl server test`. Expected: FAIL.
- [ ] **Step 4: Implement.** Use the server's own `Db` (plain JDBC; WAL; IMMEDIATE transactions). Products and labels are stored as Jackson JSON of the bridge records.
- [ ] **Step 5: Run** `mvn -q -pl server test`. Expected: PASS.
- [ ] **Step 6: Checkpoint.**

### Task 3: Server sync API and Releases page

**Files:**
- Create: `.../server/sync/Signer.java` (from the backend), `SyncController.java`, `StationAuth.java`
- Create: `.../server/releases/ReleaseCatalog.java`, `ReleasesController.java`, `StationStatusStore.java`
- Create: `templates/releases.html`; `server/releases/` (filled by Task 9); `server/keys/` (the dev key pair from the backend)
- Test: `server/src/test/java/com/boarshead/live/server/sync/SyncControllerTest.java`, `releases/ReleaseCatalogTest.java`

**Interfaces (Produces):**
- **Auth:** headers `X-Client-Id` (any non-blank station id) and `X-Client-Secret`. The secret must equal the constant `StationAuth.DEMO_SECRET = "poc-live-update-demo"`. Otherwise the server returns 401.
- **`GET /sync/manifest` returns** `{"data":{"version","sha256","signature"},"module":{"version","releaseSeq","sha256","signature","url"}|null}`.
- **`GET /sync/data`** returns exactly the bytes that `data.sha256` covers.
- **`GET /sync/module/{version}`** returns the zip bytes.
- **`POST /sync/status`** takes the body `{"stationId","moduleVersion","lastResult","at"}`. It's stored in memory per station.
- **`ReleaseCatalog`:**
  - `List<ReleaseInfo> available()` scans `releases/*.zip` and reads `module.json` from each;
  - `void publish(String version)`;
  - `void rollBackTo(String version)` copies that build to `<version>-r<seq>` with a `releaseSeq` above the current maximum, rewrites its `module.json`, then publishes it;
  - `Optional<ReleaseInfo> published()`.
- **Releases page** `GET /admin/releases`:
  - lists the available releases;
  - for each one, **Publish** (`POST /admin/releases/{v}/publish`) and **Roll back to** (`POST /admin/releases/{v}/rollback`);
  - shows the published release;
  - shows a station table (id, module version, last result, last seen).

- [ ] **Step 1: Write `SyncControllerTest`:**
  - a request without the secret gets 401;
  - the manifest's `data.sha256` equals the hex SHA-256 of the `/sync/data` body, and the signature verifies with the public key;
  - after `saveProduct`, the manifest's data version changes;
  - `module` is null until something is published.
- [ ] **Step 2: Write `ReleaseCatalogTest`** using two test zips built in the test:
  - `publish_setsManifest`;
  - `rollBackTo_createsHigherSeqCopy`: the new seq is greater than the max, and the version string ends in `-r<seq>`.
- [ ] **Step 3: Run the tests.** Expected: FAIL.
- [ ] **Step 4: Implement.** Copy the `Signer` and key loading from `poc-offline-java/backend`.
- [ ] **Step 5: Run the tests.** Expected: PASS.
- [ ] **Step 6: Checkpoint.**

### Task 4: Kernel core: SQLite, HTTP, Setup and Support

**Files:**
- Create: `station-kernel/pom.xml` (sqlite-jdbc, Jackson, Thymeleaf, htmx WebJar; shaded jar with `Enable-Native-Access: ALL-UNNAMED`; depends on `station-module-api`)
- Create: `.../kernel/KernelApp.java` (main), `db/KernelDb.java`, `db/StationLock.java`, `state/KernelState.java`
- Create: `.../kernel/web/KernelServer.java`, `web/Router.java`, `web/SetupPage.java`, `web/SupportPage.java`, `web/WaitingPage.java`
- Create: `station-kernel/src/main/resources/station-kernel/templates/{setup,support,waiting}.html`, `station-kernel/static/kernel.css`
- Test: `.../kernel/state/KernelStateTest.java`, `web/RouterTest.java`, `web/SetupPageTest.java`

**Interfaces (Produces):**
- **`KernelDb.open(Path file)`:** WAL, `synchronous=FULL`, IMMEDIATE transactions; copy this from station-host-java.
- **Kernel tables:**
  - `kernel_state(key PRIMARY KEY, value)`
  - `products(epn PRIMARY KEY, json)`, `labels(id PRIMARY KEY, json)`, `plants(code PRIMARY KEY, json)`
  - `module_migrations(version, file, checksum, applied_at)`
  - `module_history(at, version, event, detail)`, where `event` is one of `installed`, `rejected`, `switched`, `rolled_back`, `retired`
- **`KernelState`:**
  - `get/put(String key, String value)`
  - typed getters `serverUrl()`, `stationId()`, `scaleSettings()`, `printerSettings()`, `current()`, `previous()`, `badVersions()`
  - `long nextSerial()`, which runs inside an IMMEDIATE transaction
- **`record SerialSettings(String port, int baud, String framing, String delimiter, String flowControl)`**
- **`Router`:**
  - `route(Request) -> Response`;
  - `/setup`, `/support`, `/support/status.json`, `/kernel/version`, `/kernel/activity` and `/static/kernel/**` are kernel routes;
  - every other path goes to the current module generation;
  - with no module loaded, it serves `WaitingPage`;
  - with no `serverUrl`, `/` redirects to `/setup`.
- **`GET /kernel/version`** returns `{"module":"<v or null>"}`.
- **`POST /kernel/activity`** takes `{"at":epochMs}` and records the last operator input.
- **Setup page (`/setup`):**
  - fields: server URL, station id, scale port, baud, framing, delimiter, printer port, baud, framing, flow control;
  - the port fields are dropdowns filled from `Hardware` port listing (Task 5);
  - **Test connection** calls the server manifest and shows OK or the error;
  - **Save** stores the settings and calls `HardwareService.apply(...)` (Task 5).
- **Support page (`/support`):**
  - kernel version, module version, UI hash, schema version (the highest migration);
  - data version and sync time, online or offline since;
  - server URL, the update history (the last 50 rows), Metaspace used and the loaded class count.
- **`KernelServer`:** JDK `HttpServer` on `127.0.0.1:4002`, with a virtual thread per request. Copy `RequestGuard` (Host and Origin checks) and the per-process CSRF token from station-host-java and apply them to POSTs.

- [ ] **Step 1: Write `KernelStateTest`:**
  - put/get round trip;
  - `nextSerial` returns 1, then 2, after reopening the DB;
  - `badVersions` keeps the order it was added in.
- [ ] **Step 2: Write `RouterTest`:**
  - with no server URL, `/` gets a 303 to `/setup`;
  - with no module, `/` shows the waiting page containing "Waiting for first sync";
  - `/support` always gets a 200.
- [ ] **Step 3: Write `SetupPageTest`:** a POST with a valid CSRF token stores the values and redirects to `/setup?saved=1`; a POST without the token gets 403.
- [ ] **Step 4: Run** `mvn -q -pl station-kernel test`. Expected: FAIL.
- [ ] **Step 5: Implement.**
- [ ] **Step 6: Run the tests.** Expected: PASS.
- [ ] **Step 7: Checkpoint.**

### Task 5: Kernel hardware (real COM only)

**Files:**
- Create: `.../kernel/hardware/` with copies of `WindowsNative`, `WindowsSerialPort`, `WindowsPorts`, `SerialPorts`, `UsbSpec`, `SerialFraming`, `LineAssembler`, `WeightLineParser`, `ScaleReader`, `SerialPrinter` and `PrinterStatus` from `poc-hardware-bridge-java` (package renamed only)
- Create: `.../kernel/hardware/HardwareService.java` (implements `com.boarshead.live.api.Hardware`)
- Test: `.../kernel/hardware/HardwareServiceTest.java`, plus the bridge's own tests for the copied classes (copied with them)

**Interfaces:**
- **Produces `HardwareService`:**
  - `apply(SerialSettings scale, SerialSettings printer)` closes and reopens the ports, without a restart;
  - `List<SerialPorts.PortInfo> ports()`;
  - `boolean printInProgress()`;
  - the `Hardware` methods.
  - `print` holds a lock, so prints never interleave.
- **Consumes:** `SerialSettings` and `KernelState` from Task 4.
- **On non-Windows,** `apply` records `error: COM ports need Windows` in the scale and printer status and does not throw.

- [ ] **Step 1: Copy the bridge classes and their tests.** Run `mvn -q -pl station-kernel test`. Expected: the copied tests pass.
- [ ] **Step 2: Write `HardwareServiceTest`,** with the serial layer behind a package-private `PortOpener` seam:
  - `apply_withMissingPort_setsErrorStatus_andKeepsRunning`;
  - `apply_twice_closesPreviousPorts`;
  - `print_whileAnotherPrintRuns_waitsForIt`;
  - `printInProgress_trueDuringPrint`.
- [ ] **Step 3: Run the tests.** Expected: FAIL.
- [ ] **Step 4: Implement `HardwareService`.** The scale reader is the bridge's: a platform thread with a 3 s reconnect.
- [ ] **Step 5: Run the tests.** Expected: PASS.
- [ ] **Step 6: Checkpoint.**

### Task 6: Kernel sync client

**Files:**
- Create: `.../kernel/sync/SyncClient.java`, `Verifier.java` (from station-host-java), `DataApplier.java`, `SyncStatus.java`
- Test: `.../kernel/sync/SyncClientTest.java` (uses an in-test `HttpServer` serving signed fixtures)

**Interfaces:**
- **Produces `SyncClient`:**
  - `start()` polls the manifest every 10 s on a platform thread, with a fixed delay;
  - each poll catches `Throwable`;
  - `syncNow()`;
  - `SyncStatus status()` with `online`, `offlineSince`, `lastSuccess`, `lastError` and `dataVersion`.
- **Data:** when the manifest's data version differs from the local one, it downloads, verifies, then replaces all three tables plus `kernel_state.data_version` in one transaction under `StationLock`.
- **Module:**
  - it skips the module when its `releaseSeq` is at or below the current one, or when the version is in `badVersions`;
  - otherwise it downloads to `downloads/<version>.zip`, verifies, and calls `ModuleUpdater.offer(Path zip, ModuleManifest m)` (Task 7).
  - A file that fails verification is deleted, and a `rejected` history row is written.
- After each poll it POSTs `/sync/status`, best effort.

- [ ] **Step 1: Write `SyncClientTest`:**
  - `dataChange_replacesTables`;
  - `badSignature_keepsOldData_andRecordsError`;
  - `serverDown_marksOffline_keepsData` (Review focus 1);
  - `lowerReleaseSeq_isIgnored`;
  - `badVersion_isNeverDownloadedAgain`.
- [ ] **Step 2: Run the tests.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests.** Expected: PASS.
- [ ] **Step 5: Checkpoint.**

### Task 7: Module host: load, scan, migrate, self-check

**Files:**
- Create: `.../kernel/module/FilteringChildFirstClassLoader.java` (from the spike), `ModuleManifest.java`, `BytecodeScanner.java`, `MigrationRunner.java`, `Generation.java`, `KernelModuleContext.java`, `ModuleUpdater.java` (staging part)
- Test: `.../kernel/module/BytecodeScannerTest.java`, `MigrationRunnerTest.java`, `ModuleUpdaterStagingTest.java`; test modules are built by a helper from source strings with `javax.tools`

**Interfaces:**
- **`ModuleManifest`** is `module.json`: `{version, releaseSeq, mainClass, apiVersion, features:{...}}`.
- **`Generation`** holds the version, the loader, the module, a `Map<String,Handler>` for GET and for POST, and the error counters. `close()` calls `stop()`, flushes the Introspector caches for every thread group that ran module code (the spike's `flushIntrospector`), and closes the loader.
- **`BytecodeScanner.scan(Path classesDir)`** returns a list of violations. It uses the Class-File API and checks only the module's own classes under `lib/module-*.jar`. Forbidden: `java/lang/Thread.start`, `Thread.ofPlatform`, `Runtime.addShutdownHook`, `java/sql/DriverManager`, `java/net/Socket`, `java/net/ServerSocket`.
- **`MigrationRunner.run(Connection c, String version, List<Path> files)`:**
  - it runs inside the caller's open transaction;
  - a file whose name and checksum match an applied row is skipped;
  - the same name with a different checksum throws;
  - a statement outside the allow list throws, with the statement in the message.
- **`ModuleUpdater.stage(Path zip, ModuleManifest m)`** returns a `StagedGeneration` or throws `RejectedRelease(reason)`. Its steps:
  1. unpack to `modules/<version>/`;
  2. load;
  3. scan;
  4. open an IMMEDIATE transaction under `StationLock` and migrate;
  5. `start()` on an unrouted context;
  6. `selfCheck()`;
  7. in-process GET of every registered GET route with an empty query, each of which must return 200 with a non-empty body;
  8. commit only then.
- **On any failure:** roll back, `stop()`, close the loader, delete the folder, add the version to `badVersions`, and write a `rejected` history row.

- [ ] **Step 1: Write `BytecodeScannerTest`:** a class calling `new Thread(r).start()` is flagged, and a class using only `java.util` is clean.
- [ ] **Step 2: Write `MigrationRunnerTest`:**
  - `createTableMPrefix_allowed`;
  - `createTableWithoutPrefix_rejected`;
  - `dropTableProducts_rejected`;
  - `sameNameSameChecksum_skipped`;
  - `sameNameDifferentChecksum_rejected`.
- [ ] **Step 3: Write `ModuleUpdaterStagingTest`:**
  - `goodModule_stages`;
  - `moduleWhoseRouteThrows_rejected_andTableNotCreated`, which also checks that the migration was rolled back;
  - `rejectedVersion_addedToBadVersions`;
  - `folderDeletedAfterReject`.
- [ ] **Step 4: Run the tests.** Expected: FAIL.
- [ ] **Step 5: Implement.**
- [ ] **Step 6: Run the tests.** Expected: PASS.
- [ ] **Step 7: Checkpoint.**

### Task 8: Module host: switch, silent refresh, probation, rollback, restart

**Files:**
- Modify: `.../kernel/module/ModuleUpdater.java` (live part), `web/Router.java`
- Create: `.../kernel/module/Probation.java`, `ActivityTracker.java`
- Create: `station-kernel/src/main/resources/station-kernel/static/live-update.js`, served at `/static/kernel/live-update.js`
- Test: `.../kernel/module/ProbationTest.java`, `SwitchTest.java`, `RestartTest.java`

**Interfaces:**
- **`ModuleUpdater.offer(Path zip, ModuleManifest m)`** stages the release (Task 7), then waits for a switch point. A switch point is `!hardware.printInProgress() && activity.idleFor(5s)`, or 2 minutes have passed and no print is in progress.
- **At the switch:**
  - `Router.swap(Generation)`;
  - `kernel_state.previous = current`, `current = new`;
  - a `switched` history row;
  - probation starts.
- **Requests** use the generation they started with. A GET for a path that the new generation doesn't have gets a 303 to `/`.
- **`Probation`:**
  - `recordError()` counts 5xx responses and exceptions from module handlers;
  - `recordPrintFailure()` is reached via `ModuleContext.reportPrintFailure`;
  - it runs `selfCheck()` every 30 s;
  - it ends after 5 minutes;
  - its trip rule is 5 errors in 60 s, or 2 print failures, or a failed self-check.
- **On a trip:**
  - swap back to the previous generation, which stays loaded until probation ends;
  - close the bad generation;
  - add it to `badVersions`;
  - write a `rolled_back` history row with the reason;
  - set `current = previous`.
- **When probation ends:** close the previous generation and delete its folder; write a `retired` row.
- **First-install trip** (no previous generation): unload, and the waiting page shows the reason.
- **Restart:** `KernelApp` starts `current` through `stage` (the migrations are already applied, so they're skipped). If that fails, it starts `previous`. Failing that too, the waiting page shows.
- **`live-update.js`:**
  - it stores the page's module version from `<meta name="module-version">`;
  - it polls `/kernel/version` every 2 s;
  - it POSTs `/kernel/activity` on `keydown` and `pointerdown`, throttled to one per second;
  - it reloads only when the version differs and there has been no local input for 5 s;
  - it restores `<form data-keep>` fields from `sessionStorage` on load and saves them on `input`.

- [ ] **Step 1: Write `ProbationTest`** with an injected `Clock`:
  - `fiveErrorsIn60s_trips`;
  - `fourErrors_noTrip`;
  - `twoPrintFailures_trip`;
  - `failedSelfCheck_trips`;
  - `after5Minutes_noTrip_andRetires`.
- [ ] **Step 2: Write `SwitchTest`:**
  - `noSwitchWhilePrinting`;
  - `noSwitchWithRecentActivity_thenSwitchAfterIdle`;
  - `switchAfter2MinutesEvenIfActive_butNotMidPrint` (Review focus 3);
  - `inFlightRequestFinishesOnOldGeneration`;
  - `missingRouteAfterSwitch_redirectsToStart`.
- [ ] **Step 3: Write `RestartTest`** (Review focus 4):
  - `restartDuringProbation_startsCurrent`;
  - `currentFailsSelfCheck_startsPrevious`;
  - `bothFail_showsWaiting`.
- [ ] **Step 4: Run the tests.** Expected: FAIL.
- [ ] **Step 5: Implement.**
- [ ] **Step 6: Run the tests.** Expected: PASS.
- [ ] **Step 7: Checkpoint.**

### Task 9: Station module and its six releases

**Files:**
- Create: `station-module/pom.xml`:
  - it depends on `station-module-api` (provided), Thymeleaf, Jackson and htmx;
  - a property `release` selects one of `v1|v2|v2-bad-check|v2-bad-runtime|v3|v4`;
  - the assembly writes `server/releases/<release>.zip` with `module.json`, `lib/module-<release>.jar` plus its dependency jars, and `migrations/`.
- Create: `.../module/StationModuleImpl.java`, `Features.java`, `pages/PrintPage.java`, `pages/ProductsPage.java`, `pages/LabelsPage.java`, `pages/HistoryPage.java`, `print/LabelDataFactory.java` and the label classes copied from the bridge
- Create: `station-module/src/main/resources/module/templates/{layout,print,products,labels,history}.html`
- Create: `station-module/migrations/V1__print_history.sql`, `V2__drop_print_history.sql`
- Create: `scripts/build-releases.sh` and `scripts/build-releases.ps1`, which run `mvn -pl station-module package -Drelease=<r>` for all six
- Test: `.../module/PrintPageTest.java`, `FeaturesTest.java` (with a fake `ModuleContext`)

**Interfaces:**
- **`Features`** is read from `module.json`:
  - `history` is true in v2, v2-bad-check and v2-bad-runtime;
  - `fault` is `none`, `render` (v2-bad-check) or `print` (v2-bad-runtime).
- **Migrations per release:**
  - v1 and v3: none;
  - v2, v2-bad-check, v2-bad-runtime: `V1__print_history.sql`, byte-identical in all three;
  - v4: `V2__drop_print_history.sql` (`DROP TABLE m_print_history`).
  - v3 ships no migration, and the table stays.
- **Menu:** `layout.html` renders Print · Products · Labels, plus Print history when `features.history`, plus Support (a link to `/support`). The header shows the module version, online or offline, and the sync time.
- **Print page:**
  - `GET /` and `POST /print`;
  - `GET /fragments/weight`, polled every 1 s;
  - `GET /fragments/preview?product=&label=`.
  - The form has `data-keep` and holds plant, product, label, lot (prefilled `yyMMdd` of today) and one input per custom field of the selected label.
  - `POST /print`:
    - builds values with `LabelDataFactory`, using `ctx.nextSerial()` for the box serial;
    - renders ZPL with `LabelRenderer` and calls `hardware().print`;
    - in v2+, inserts into `m_print_history(at, epn, label_id, weight, serial)`;
    - when the print fails, calls `ctx.reportPrintFailure` and shows "Print didn't go through, press Print again";
    - when `fault=print`, it throws before printing.
  - A product or label that is no longer in the synced data gets "That product is no longer available" and clears the selection (Review focus 5).
- **Products and Labels pages** are read-only lists of the synced data. Labels shows an HTML preview built from the layout boxes.
- **History page** `GET /history` lists the last 100 prints. With `fault=render`, it throws.
- Each page includes `<meta name="module-version">` and `/static/kernel/live-update.js`.

- [ ] **Step 1: Write `PrintPageTest`:**
  - `print_buildsZplWithProductAndWeight`;
  - `print_v2_insertsHistoryRow`;
  - `print_failure_reportsAndShowsMessage`;
  - `deletedProduct_showsNoLongerAvailable` (Review focus 5);
  - `unstableWeight_printButtonDisabled`.
- [ ] **Step 2: Write `FeaturesTest`:** v1 has no history route, v2 has `/history`, and v3 has none again.
- [ ] **Step 3: Run** `mvn -q -pl station-module test`. Expected: FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run the tests.** Expected: PASS.
- [ ] **Step 6: Run `scripts/build-releases.sh`.** Expected: six zips in `server/releases/`. `V1__print_history.sql` must have the same SHA-256 in the three v2 zips.
- [ ] **Step 7: Checkpoint.**

### Task 10: End-to-end on the Mac, Windows dist and TEST.md

**Files:**
- Create: `station-kernel/src/test/java/.../EndToEndIT.java`. It starts the server on a random port and the kernel against it, with a fake `Hardware` injected through a test-only constructor.
- Create: `dist/` scripts: `scripts/package-dist.sh` builds `dist/server-dist.zip` (server jar, `releases/`, `run-server.bat`) and `dist/station-dist.zip` (kernel jar, `run-station.bat`).
- Create: `run-server.bat`. It prints `netsh advfirewall firewall add rule name="poc-live-update 4000" dir=in action=allow protocol=TCP localport=4000` and the laptop's IPv4 addresses, then starts the jar.
- Create: `run-station.bat`. It uses `jre\bin\java.exe` if present, otherwise `JAVA_HOME`, with `--enable-native-access=ALL-UNNAMED`.
- Create: `docs/TEST.md` and `README.md`

**Interfaces:** Consumes everything above.

- [ ] **Step 1: Write `EndToEndIT`.** It walks the design's release table in order and asserts on what the station serves:
  - v1 is live;
  - v2-bad-check is rejected and v1 is still live;
  - v2-bad-runtime goes live, two failed prints roll it back to v1, and `m_print_history` still exists;
  - v2 is live and `/history` gives 200;
  - v3 is live, `/history` gives a 303 to `/`, and the menu has no history entry;
  - v4 is live and `m_print_history` is gone;
  - a product edited on the server shows on `/products` after `syncNow()`.
- [ ] **Step 2: Run** `mvn -q verify`. Expected: all unit tests and `EndToEndIT` pass.
- [ ] **Step 3: Run `scripts/package-dist.sh`.** Expected: two zips under `dist/`.
- [ ] **Step 4: Write `TEST.md`.**
  - It covers each release-table row on the two Windows machines.
  - Each step says what to click on the laptop, what the operator should and should not see on the station, and what Support should show.
  - Before the releases, there's a real print with live weight and a product change synced.
  - At the end, there's the memory loop: run Roll back to v3 and v4 50 times, and compare Metaspace on Support.
- [ ] **Step 5: Checkpoint.**
