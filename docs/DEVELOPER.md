# poc-live-v2: developer guide

The daily loop: run the server and a dev kernel side by side, change the module's pages and Java code, and see the change in the browser without restarting anything. Set up the two run configurations from the [README](../README.md#quick-start-for-a-developer-intellij) first, or follow [Run from a terminal](#run-from-a-terminal) or [Run from VS Code](#run-from-vs-code). If something does not start, see [Common problems](#common-problems).

## Run the server and the dev kernel

1. Build the module once. The dev kernel loads it from `station-module/target/module-dir`:

   ```
   mvn -pl station-module -am package -DskipTests
   ```

   This builds v1, which has the fewest pages. To work on another release, add `-Drelease=v7` (or any other release name) here and in every later build command. `module-dir` holds the last release built: after `scripts/build-releases.sh` that is v7, and a later build without `-Drelease` puts v1 back.
2. Run **ServerApplication** in IntelliJ. It listens on port 4000.
3. Run **KernelApp** with `--dev`. The console prints:

   ```
   station kernel listening on http://127.0.0.1:4002
   DEV MODE: state in .../.station-dev, module from .../station-module/target/module-dir, ui from .../station-module/src/main/resources, simulated hardware at http://127.0.0.1:4002/kernel/dev/hardware
   database: SQLite ...
   dev reload: staged dev-... from .../station-module/target/module-dir
   ```

4. Open `http://127.0.0.1:4002`. The Print page shows within a few seconds. Without the server running, the station still starts, but it has no products or labels to show until its first sync. The header shows a version such as `dev-1765239600000`: every dev load gets a new `dev-<number>` version so the kernel always treats it as an upgrade.

The dev kernel differs from a real station in these ways:

- Setup is filled with server `http://127.0.0.1:4000`, station id `1` and UP `VILLARICA` if it is empty. Values typed on the Setup page later are kept.
- Products, labels and other synced tables still come from the server, filtered for the station's UP. Releases published on the server are ignored; the module always comes from the build folder.
- There is no probation and no wait for an idle operator. A new build goes live as soon as it passes self-check.
- The scale and printer are simulated.
- The browser does not open by itself.
- The database, module copies and `kernel.log` are in `.station-dev/` in the working directory.

These flags change the defaults: `--server-url=`, `--station-id=`, `--module-dir=`, `--ui-dir=` and `--state-dir=`. The system property `-Dstation.home=` moves the folder that `.station-dev` is created in.

## Run from a terminal

A Java 25 JDK and Maven 3.9 must be on the PATH; `mvn -v` shows which Java Maven uses. On a Mac with several JDKs, run `export JAVA_HOME=$(/usr/libexec/java_home -v 25)` first. All commands start in the project folder (the repository root). For PowerShell, see [Build on Windows](#build-on-windows-powershell).

1. Build the server and kernel jars, the module, and the release zips:

   ```
   mvn -pl server,station-kernel,station-module -am package -DskipTests
   scripts/build-releases.sh
   ```

2. Start the server in one terminal. It has to run inside `server`, where it finds `keys/`, `releases/` and its database:

   ```
   cd server && java -jar target/server-0.1.0-SNAPSHOT-exec.jar
   ```

3. Start the dev kernel in a second terminal, from the project folder:

   ```
   java --enable-native-access=ALL-UNNAMED -jar station-kernel/target/station-kernel-0.1.0-SNAPSHOT.jar --dev
   ```

4. Open `http://127.0.0.1:4002`.

Ctrl+C stops either one. Page and module changes reload as described in [Change a page](#change-a-page) and [Change backend code](#change-backend-code). A change to the server or the kernel needs the step 1 `mvn` command and a restart of that process. Stop the kernel before rebuilding its jar: replacing the jar under a running kernel can break it.

## Run from VS Code

1. Install the **Extension Pack for Java** from Microsoft. Java 25 needs a recent version of its **Language Support for Java** extension, so update it if VS Code says the Java version is not supported.
2. If more than one JDK is installed, tell VS Code which one is Java 25 in the user `settings.json` (`/usr/libexec/java_home -v 25` prints the path on a Mac):

   ```json
   "java.configuration.runtimes": [
     { "name": "JavaSE-25", "path": "/path/to/jdk-25", "default": true }
   ]
   ```

3. **File > Open Folder** and pick the project folder. Wait until the status bar shows the Java projects as imported.
4. Build the module and the release zips once in the VS Code terminal. VS Code compiles the Java code itself, but it does not write `module-dir` or the release zips:

   ```
   mvn -pl station-module -am package -DskipTests
   scripts/build-releases.sh
   ```

5. Create `.vscode/launch.json` in the project folder:

   ```json
   {
     "version": "0.2.0",
     "configurations": [
       {
         "type": "java",
         "name": "Server",
         "request": "launch",
         "mainClass": "com.boarshead.live.server.ServerApplication",
         "projectName": "server",
         "cwd": "${workspaceFolder}/server"
       },
       {
         "type": "java",
         "name": "Station kernel (dev)",
         "request": "launch",
         "mainClass": "com.boarshead.live.kernel.KernelApp",
         "projectName": "station-kernel",
         "args": "--dev",
         "vmArgs": "--enable-native-access=ALL-UNNAMED",
         "cwd": "${workspaceFolder}"
       }
     ]
   }
   ```

   `cwd` matters for the same reason as in IntelliJ: the server looks for `keys/`, `releases/` and its database in its working folder.
6. In the **Run and Debug** view, start **Server**, then **Station kernel (dev)**. Open `http://127.0.0.1:4002`.

Breakpoints work in server and kernel code. Module code is loaded from `module-dir` by the kernel, not from the VS Code build, so after a Java change in `station-module` run the `mvn` command from step 4 again, as in [Change backend code](#change-backend-code).

## Which module to change for a new feature

A feature with a page, a handler and a table usually changes `station-module` only. The server stays running and you publish a release zip to it. What changes depends on where the feature's data lives:

| The feature needs | What you change | Server redeploy? |
|---|---|---|
| A new page, a new handler, new logic | `station-module` | No |
| A table the station owns, such as print history | `station-module`, with an `m_*` migration in the release | No |
| Data that comes from the server, such as allergens | `station-module` and `server` | Yes, once, before you publish the release |
| A page only the administrator uses, such as reason codes | `server` | Yes. No release, and stations notice nothing |

`station-kernel` does not change in any of these. A new server table reaches the station as `synced_<name>` with no kernel work. The kernel changes only when the module needs something new from the machine: a new device, or a new method in `station-module-api`.

For the first two rows:

1. Edit the template, the handler and the migration in `station-module`. See [Change a page](#change-a-page), [Change backend code](#change-backend-code) and [Add a module table with a migration](#add-a-module-table-with-a-migration).
2. Try it on the dev kernel.
3. Publish it. See [Publish work in progress to a test station](#publish-work-in-progress-to-a-test-station). The server stores and signs the zip, and stations usually switch to it within about 15 seconds, or up to about 2 minutes later while the operator is busy. Nobody restarts the server or visits a station.

For the third row, follow [Add a synced table end to end](#add-a-synced-table-end-to-end-allergens). Deploy the server change first, so the table is already syncing, and publish the release that reads it afterwards. A release that reads a table the station does not have yet fails its self-check and is rejected.

## Change a page

Templates are in `station-module/src/main/resources/module/templates/`. Static files go in `station-module/src/main/resources/module/static/` (create the folder) and are served at `/static/module/<file>`.

1. Edit and save the file in IntelliJ. No build is needed.
2. A static file shows on the next browser refresh.
3. A template edit shows after the kernel reloads the module, 2 to 3 seconds after the save. The open page then refreshes itself, once nobody has typed or clicked in it for 5 seconds.

## Change backend code

1. Edit the Java code under `station-module/src/main/java/`.
2. Rebuild:

   ```
   mvn -pl station-module -am package -DskipTests
   ```

   Add the `-Drelease` you are working on, or the dev kernel goes back to v1. A Maven run configuration in IntelliJ with the same command line saves typing. The IDE's own build (IntelliJ **Build**, or VS Code compiling on save) is not enough, because it does not write `module-dir`.
3. The kernel notices the new `module-dir` and reloads within a few seconds. The page refreshes itself.

To force a reload, click **Reload module** on `http://127.0.0.1:4002/kernel/dev/hardware`. **Last reload** on that page shows the result, for example `staged dev-... from ...` or `rejected: <reason>`.

Changes to `station-kernel` or `station-module-api` need a kernel restart in IntelliJ. A real station gets them only when someone installs the new `station-kernel.jar` from `dist/station-dist.zip` by hand; releases carry module code only.

## Debug

For server and kernel code, start the run configuration with **Debug** in IntelliJ or VS Code.

From a terminal, add this option before `-jar` and attach the IDE's remote debugger to port 5005:

```
-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:5005
```

Module code runs inside the kernel process, so its breakpoints go through the kernel's debugger too. Rebuild the module first, so the line numbers match the source. This was checked with `jdb` attached to a dev kernel, not from an IDE.

Exceptions from a page are printed on the kernel's console and in `.station-dev/kernel.log`. On a full page load the browser shows only "Something went wrong". On a request sent by htmx the page does not change, so look at the log or the browser's network tab.

`http://127.0.0.1:4002/support/db` shows the station's tables. `mvn verify` runs the automated tests; [TEST.md](TEST.md#automated-tests) has the commands for one module or one class.

## Common problems

| What you see | Cause and fix |
|---|---|
| Maven: `release version 25 not supported` | Maven runs on an older JDK. Set `JAVA_HOME` to Java 25 and check with `mvn -v`. |
| Kernel: `cannot bind 127.0.0.1:4002` | Another kernel is running. Stop it. |
| Server: `Database may be already in use` | Another server is running in the same folder. Stop it. |
| Server: `NoSuchFileException: keys/ed25519-private-key.pem` | The working directory is not `server`. |
| Station page stays on "Waiting for first sync" in dev mode | There is no build in `module-dir`. **Last reload** on `/kernel/dev/hardware` says `no module.json in ...`. Build the module. |
| Pages you had are gone after a rebuild | The build ran without `-Drelease`, so it is v1. |
| The change does not show | Read **Last reload** on `/kernel/dev/hardware`. A rejected build leaves the previous one running. |

To start again with an empty station, stop the kernel and delete `.station-dev/`. To start again with an empty server, stop it and delete `server/server-data.mv.db`; the next start loads the seed data. Delete any `wip-*.zip` and `*-r<number>.zip` in `server/releases/` too. A real station that already took one of those releases will ignore the lower sequences that follow, so reset it as well.

The repository has no `.gitignore`. `target/`, `.station-dev/`, `.vscode/` and `server/server-data.mv.db` show up as untracked files; do not commit them.

## Use the simulated hardware

Open `http://127.0.0.1:4002/kernel/dev/hardware`.

- **Scale:** set the weight in lb, **stable**, and an error text, then click **Set scale**. A non-empty error makes the scale report an error.
- **Printer:** choose a status (`ready`, `busy`, `paused`, `offline`, `error`) and a detail, then click **Set printer**. Any status other than `ready` makes the next print fail, which is how to test the "Print didn't go through" path.
- **Printed labels:** the last 50 labels the module sent, newest first, as ZPL, moved by the printer shift set on Setup. **Print ruler** on the Support page and **Print calibration label** on the station's Labels page show up here too.

The real scale and printer, and their Setup fields, are described in [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md).

## Where the pages live

[STATION-RUNTIME.md](STATION-RUNTIME.md) explains what happens inside the station when a page is opened: the request path, template rendering, how module code is loaded, and the database rules.

There are two sets of pages, and they share no code:

| Pages | Who uses them | Code | How a change reaches users |
|---|---|---|---|
| Server pages (`http://HOST:4000/admin/...`) | The administrator | `server/`: Spring controllers and Thymeleaf templates | Rebuild and restart the server |
| Station pages (`http://127.0.0.1:4002/...`) | The operator | `station-module/`: page classes and Thymeleaf templates | Publish a release; stations switch by themselves |

"A page on the station" means a page in `station-module`. The kernel only hosts it. The kernel's own pages are Setup, Support and the Database page (`/support/db`), and they change only when the kernel jar is reinstalled, so do not put operator features there.

The paths `/setup`, `/support`, `/kernel/...` and `/static/...` belong to the kernel. A module page can use any other path.

## Add a page to the server only (reason codes)

Reason codes are a good example: the administrator maintains them, and stations never see them. Nothing in `station-module`, `station-kernel` or `SyncedTables.java` changes, and no release is published.

1. **Table.** A server-only table is created by the class that owns it, in its constructor, as `StationRecords` does. Do not add it to `SyncedTables.java`; that list is what stations receive.

   ```java
   @Component
   public class ReasonCodes {

       public record Reason(String code, String description) {
       }

       private final Db db;

       public ReasonCodes(Db db) {
           this.db = db;
           db.write(c -> {
               try (Statement s = c.createStatement()) {
                   s.execute("CREATE TABLE IF NOT EXISTS reason_codes(code VARCHAR PRIMARY KEY, description VARCHAR NOT NULL)");
               }
               return null;
           });
       }

       public List<Reason> all() {
           return db.read(c -> {
               List<Reason> out = new ArrayList<>();
               try (Statement s = c.createStatement();
                    ResultSet rs = s.executeQuery("SELECT code, description FROM reason_codes ORDER BY code")) {
                   while (rs.next()) {
                       out.add(new Reason(rs.getString(1), rs.getString(2)));
                   }
               }
               return out;
           });
       }

       public void save(String code, String description) {
           db.write(c -> {
               try (PreparedStatement s = c.prepareStatement("MERGE INTO reason_codes(code, description) KEY(code) VALUES (?, ?)")) {
                   s.setString(1, code);
                   s.setString(2, description);
                   s.executeUpdate();
               }
               return null;
           });
       }
   }
   ```

   Put it in `server/src/main/java/com/boarshead/live/server/data/`.

2. **Controller.** Add `ReasonCodesController.java` in `server/.../admin/`. A `GET` method fills the model and returns the template name; a `POST` method saves and redirects.

   ```java
   @Controller
   @RequestMapping("/admin/reason-codes")
   public class ReasonCodesController {

       private final ReasonCodes reasons;

       public ReasonCodesController(ReasonCodes reasons) {
           this.reasons = reasons;
       }

       @GetMapping
       public String list(Model model) {
           model.addAttribute("reasons", reasons.all());
           return "reason-codes";
       }

       @PostMapping
       public String save(@RequestParam String code, @RequestParam String description) {
           reasons.save(code.strip(), description.strip());
           return "redirect:/admin/reason-codes";
       }
   }
   ```

3. **Template.** Add `server/src/main/resources/templates/reason-codes.html`. Copy `workstations.html` for the frame: the first line pulls in the shared layout, and the title passed to `page(...)` is what the menu compares against.

   ```html
   <html lang="en" xmlns:th="http://www.thymeleaf.org" th:replace="~{layout :: page('Reason codes', ~{::main})}">
   <body>
   <main>
     <div class="admin-page">
       <h1>Reason codes</h1>
       <form method="post" action="/admin/reason-codes">
         <input name="code" placeholder="Code" required>
         <input name="description" placeholder="Description" required>
         <button type="submit">Save</button>
       </form>
       <table class="data-table">
         <tr th:each="r : ${reasons}"><td th:text="${r.code}"></td><td th:text="${r.description}"></td></tr>
       </table>
     </div>
   </main>
   </body>
   </html>
   ```

4. **Menu.** Add one line to `server/src/main/resources/templates/layout.html`, next to the others:

   ```html
   <a href="/admin/reason-codes" th:attr="aria-current=${title == 'Reason codes'} ? 'page'">Reason codes</a>
   ```

5. **Run it.** Restart **ServerApplication** and open `http://localhost:4000/admin/reason-codes`.
6. **Deploy it.** Build the server jar, stop the server, replace `server.jar`, and start it again. Keep `server-data.mv.db`, `keys/` and `releases/`. Stations keep working while the server is down and sync again when it is back.

The server's data version does not change, because nothing a station receives changed. If you later want stations to have the table, that is [Add a synced table end to end](#add-a-synced-table-end-to-end-allergens).

`StationsController`, `workstations.html` and `StationRecords` are a complete working example of the same pattern.

## Add a page to the station only (today's boxes)

This page lists the boxes printed on this station. It needs no server change: the data is already in the station's own table `m_box` (release v6).

1. **Page class.** Add `BoxesPage.java` in `station-module/src/main/java/com/boarshead/live/module/pages/`. A page class registers its paths and returns HTML. There are no Spring annotations on the station.

   ```java
   public final class BoxesPage {

       private final ModuleContext ctx;
       private final Views views;

       public BoxesPage(ModuleContext ctx, Views views) {
           this.ctx = ctx;
           this.views = views;
       }

       public void register(Routes routes) {
           routes.get("/boxes", r -> {
               var rows = ctx.db().query(
                       "SELECT b.serial, b.net_lb, b.printed_at, p.epn, p.lot FROM m_box b"
                               + " JOIN m_pallet p ON p.id = b.pallet_id ORDER BY b.id DESC LIMIT 100");
               return Response.html(views.page("boxes", Map.of("rows", rows)));
           });
       }
   }
   ```

2. **Register it.** In `StationModuleImpl.start`, add one line. Put it behind a feature flag if older releases must not have the page:

   ```java
   if (features.pallets()) {
       new BoxesPage(ctx, views).register(ctx.routes());
   }
   ```

3. **Template.** Add `station-module/src/main/resources/module/templates/boxes.html`. Copy `history.html`: it has the three `layout` lines every station page needs (head, header, nav). A query row is a map, so a column is read as `${row['serial']}`.

   ```html
   <html lang="en" xmlns:th="http://www.thymeleaf.org">
   <head th:replace="~{layout :: head('Boxes')}"></head>
   <body>
   <header th:replace="~{layout :: header}"></header>
   <main>
     <h1>Boxes</h1>
     <table>
       <tr><th>Serial</th><th>Prod #</th><th>Lot</th><th>Net (lb)</th><th>Printed</th></tr>
       <tr th:each="row : ${rows}">
         <td th:text="${row['serial']}"></td><td th:text="${row['epn']}"></td><td th:text="${row['lot']}"></td>
         <td th:text="${row['net_lb']}"></td><td th:text="${row['printed_at']}"></td>
       </tr>
     </table>
   </main>
   <nav th:replace="~{layout :: nav}"></nav>
   </body>
   </html>
   ```

4. **Menu.** Add `<a href="/boxes">Boxes</a>` to the `nav` fragment in `templates/layout.html`.
5. **Self-check.** If the page reads a table or calls something a station might lack, exercise it in `StationModuleImpl.selfCheck`, as the `m_pallet` query there does. A release whose self-check fails is rejected and the operator stays on the old version. Without the check, the page fails in front of the operator instead.
6. **Try it.** Rebuild with `mvn -pl station-module -am package -DskipTests -Drelease=v6` and open `http://127.0.0.1:4002/boxes` on the dev kernel.
7. **Deploy it.** Give it a new release profile with a higher `releaseSeq` ([Create a new release profile](#create-a-new-release-profile)) and publish it. The server is not rebuilt or restarted.

## Where a station page gets its data

A station page cannot call the server. It has only what the kernel hands the module through `ModuleContext`, which is why it keeps working offline.

| The page needs | Use | Example in the code |
|---|---|---|
| Products, labels, the station's UP | `catalog.read(ctx.data())`, then `products()`, `product(epn)`, `labelsFor(epn)`, `up()` | `ProductsPage`, `PrintPage` |
| Any other synced table | `ctx.data().rowsJson("name")` for the rows as JSON, or SQL on `synced_name` with `json_extract` | `ProductsPage.allergensByProduct` |
| Whether a synced table is there | `ctx.data().tables()` | `ProductsPage` |
| Records the station itself made | `ctx.db().query(...)` on an `m_*` table | `HistoryPage`, `PalletStore` |
| To save something | `ctx.db().update(...)`: one `INSERT`, `UPDATE` or `DELETE` on an `m_*` table | `PalletStore` |
| The weight and scale state | `ctx.hardware().scale()` | `PrintPage` weight fragment |
| The printer state, or to print | `ctx.hardware().printer()`, `ctx.hardware().print(zpl)` | `PrintPage.print` |
| The printer's resolution and text font from Setup | `ctx.hardware().printerDpi()`, `ctx.hardware().printerFont()` | `StationPrinter` |
| The next box serial | `ctx.nextSerial()` | `PrintPage.print` |
| The station id | `ctx.stationId()` | `PrintPage.print` |
| To write a failed print to the kernel log (it does not cause a rollback) | `ctx.reportPrintFailure(reason)` | `PrintPage` |
| To send a record to the server | `ctx.outbox().add(kind, id, json)` | `PrintPage.closePallet` |
| How many records still wait | `ctx.outbox().waiting()` | Pallet panel |
| What the user typed or clicked | `request.query()` for a link or GET form, `request.form()` for a POST | `PrintPage.print` |
| Which features this release has | `features.pallets()` and the other flags | `StationModuleImpl.start` |

What is not there: the server's own tables that are not synced (reason codes, the product-to-UP rows, other UPs' data), the kernel's tables, files, and the network. If a page needs server data that is not in the list above, the server has to sync it first.

The server URL, the station id, the UP, the scale port and the printer settings (connection, resolution, text font, shift) are set on the kernel's Setup page. A module page reads the UP through `catalog.up()` and cannot change any of them.

## More samples

### A station form that saves

1. Add the table with a migration ([Add a module table with a migration](#add-a-module-table-with-a-migration)).
2. Register a `POST` path next to the `GET`:

   ```java
   routes.post("/notes", r -> {
       String note = Params.get(r.form(), "note");
       if (!note.isEmpty()) {
           ctx.db().update("INSERT INTO m_print_notes(at, note) VALUES (?, ?)", Instant.now().toString(), note);
       }
       return Response.redirect("/notes");
   });
   ```

3. In the template, a plain `<form method="post" action="/notes">` is enough. The kernel refuses a POST without its token, and the script in the shared layout adds the token to every form on the page. A POST sent from outside the page, with curl for example, gets `403 Forbidden`.
4. Redirect after saving, so a browser refresh does not save twice.

### A part of a page that refreshes itself

The weight on the Print page is the example. The template asks for a fragment every second, and the page class serves only that piece:

```html
<div id="weight" hx-get="/fragments/weight" hx-trigger="every 1s" hx-swap="innerHTML">...</div>
```

```java
routes.get("/fragments/weight", r -> Response.html(views.fragment("print", "weight", model)));
```

`views.fragment(template, name, model)` renders the block marked `th:fragment="name"` in that template. Use it for anything that changes without a click: a status line, a counter, a list that depends on another field (the Label list is filled this way when the product changes).

### Server data shown on a station page

Two changes, in this order: the server syncs the table, then a release reads it. [Add a synced table end to end](#add-a-synced-table-end-to-end-allergens) is the full walk-through.

### Station data shown on a server page

The module queues the record, and a server page reads it. [Send station records to the server](#send-station-records-to-the-server) covers the station half; the server half is a page like the reason-codes sample that calls `StationRecords.list("your-kind")`, as `StationsController` does for pallets.

### A value that differs per UP

Add the field to `ProductUp.OVERRIDABLE` on the server. The product form then shows it on every UP row, `CatalogRepository.snapshotJson(up)` merges it into the product each station receives, and the module reads it as a normal product field. No station code knows the value was overridden.

### Turn a feature on in one release and off in another

Put the code behind a flag: a default in the `<properties>` block of `station-module/pom.xml`, a line in `src/main/manifest/module.json`, and a method in `Features.java`. Each release profile sets the flag. The page is registered, the menu link shown and the self-check run only when the flag is on. `history`, `allergens` and `pallets` all work this way.

## Build on Windows (PowerShell)

`scripts/build-releases.sh` and `scripts/package-dist.sh` are bash scripts. In PowerShell, run the Maven commands directly from the project folder. Keep the quotes: without them PowerShell splits a `-D` argument at the dot.

One release:

```powershell
mvn -pl station-module -am package -DskipTests "-Drelease=v6" "-Dreleases.dir=$PWD\server\releases"
```

Every release, pasted as one line (add a new release name to the list):

```powershell
foreach ($r in 'v1','v2-bad-check','v2-bad-runtime','v2','v3','v4','v5','v6','v7') { mvn -q -pl station-module -am package -DskipTests "-Drelease=$r" "-Dreleases.dir=$PWD\server\releases"; if ($LASTEXITCODE -ne 0) { break } }
```

The server and kernel jars:

```powershell
mvn -pl server,station-kernel -am package -DskipTests
```

To run them, use two PowerShell windows, both starting in the project folder. The server:

```powershell
cd server
java -jar target/server-0.1.0-SNAPSHOT-exec.jar
```

The dev kernel:

```powershell
java --enable-native-access=ALL-UNNAMED -jar station-kernel/target/station-kernel-0.1.0-SNAPSHOT.jar --dev
```

To publish in one step, quote the server argument: `"-Dpublish.server=http://HOST:4000"`.

With Git for Windows installed, `bash scripts/build-releases.sh` also works. These PowerShell commands have not been run on Windows yet.

## Add a module table with a migration

Module tables must be named `m_<something>`. A migration may only contain `CREATE TABLE m_*`, `CREATE INDEX ... ON m_*`, `ALTER TABLE m_* ADD ...`, `DROP TABLE m_*`, and `INSERT`, `UPDATE` or `DELETE` on `m_*` tables. Anything else rejects the release.

1. Add a file to `station-module/migrations/`, for example `V4__print_notes.sql`:

   ```sql
   CREATE TABLE m_print_notes (
     id INTEGER PRIMARY KEY,
     at TEXT NOT NULL,
     note TEXT NOT NULL
   );
   ```

2. Ship it from a release profile in `station-module/pom.xml` by setting `<migrations.include>V*.sql</migrations.include>`. The value is one file name or Ant pattern. The default build includes no migrations. A release must carry every migration its code needs, because a station may not have run the earlier ones: with `V4__print_notes.sql` alone and `pallets` on, a new station rejects the release with `no such table: m_pallet`. `V*.sql` takes them all, runs them in number order and skips those already applied.
3. In the module code, read and write it through `ctx.db()`: `query(sql, args...)` for one `SELECT`, `update(sql, args...)` for one `INSERT`, `UPDATE` or `DELETE` on an `m_*` table.
4. Build with that profile, for example `-Drelease=v8` from [Create a new release profile](#create-a-new-release-profile). The dev kernel runs the migration on reload.

A migration file that has run is recorded with its checksum. A file with the same name is skipped, and a file with the same name but different content rejects the release. While developing, if you edit a migration that already ran, stop the kernel, delete `.station-dev`, and start it again.

Migrations are never undone. To remove a table, first ship a release whose code no longer uses it, then a later release with `DROP TABLE m_<name>`, as v3 and v4 do.

## Send station records to the server

Synced tables only travel from the server to the station. For records made on the station, the module gives them to the kernel's upload queue:

```java
ctx.outbox().add("pallet", pallet.sscc(), json);
```

The kernel keeps the record in its own table `kernel_outbox`, posts it to `/sync/outbox` on the next poll, and retries until the server answers. The server stores each `kind` and `id` pair once, so a repeat does no harm. `ctx.outbox().waiting()` is the number not yet sent, and Support shows it too.

v6 is the worked example. `PalletStore` keeps the open pallet in `m_pallet` and `m_box`, and `PrintPage.closePallet` prints the pallet label, queues the pallet with its boxes as one JSON record, then marks it closed. On the server, `StationRecords` stores what arrives and `StationsController` shows records of kind `pallet` on the Transactions page. A new kind of record needs no kernel change: pick a new `kind`, queue it in the module, and read it on the server.

## Data by UP

`CatalogRepository.snapshotJson(up)` builds what one UP's stations receive: products with a row in `product_ups` for that UP (the row's override values replace the product's own), labels whose UP scope includes it, and a `plants` table holding only that UP. The station sends its UP in the `X-Station-Up` header. In the module, `Catalog.up()` is the station's UP and `Catalog.labelsFor(epn)` lists the labels for a product, most specific first.

## Add a synced table end to end (allergens)

A synced table is server data that every station gets a read-only copy of. The kernel has no code for any particular table: the server lists the tables, and the kernel copies whatever the list contains. Allergens are the worked example; all the code below is already in place.

### 1. Server: list the table

Add the table and its key column to `server/src/main/java/com/boarshead/live/server/data/SyncedTables.java`:

```java
new Table("allergens", "code"),
new Table("product_allergens", "id"));
```

At start-up the server creates each listed table in H2 as `<name>(<key column> VARCHAR PRIMARY KEY, json VARCHAR)`, one JSON document per row. When the list changes, the server raises the data version, so every station downloads the snapshot again.

### 2. Server: fill it

- A record for the row: `Allergen(code, name)` and `ProductAllergen(id, epn, allergen)` in the `data` package.
- Read and write methods in `CatalogRepository` (`allergens()`, `saveAllergen`, `deleteAllergen`, `setProductAllergens`). Use its private `upsert`, `put` and `delete` helpers; the write methods raise the data version, which is what makes stations sync.
- Seed data in `server/src/main/resources/seed/allergens.json`, loaded by `Seed.allergensIfEmpty()` when the table is empty.
- An admin page: `AllergensController` at `/admin/allergens`, the template `templates/allergens.html`, and a link in `templates/layout.html`.

Restart the server.

### 3. Station: what the kernel does

Within about 10 seconds the kernel downloads the snapshot and stores each table as `synced_<name>(key, json)`, here `synced_allergens` and `synced_product_allergens`. It creates tables that are new and drops tables that are no longer listed. Check them on `http://127.0.0.1:4002/support/db`.

### 4. Module: read it

The module API is `ctx.data()` (`SyncedData`):

- `tables()`: the synced tables this station has.
- `rowsJson(table)`: the rows as a JSON array, or `[]` when the table is not synced.
- `SyncedData.sqlName(table)`: the SQL name, `synced_<name>`.

Module SQL can read and JOIN `synced_*` tables but cannot write them. The v5 Products page (`station-module/src/main/java/com/boarshead/live/module/pages/ProductsPage.java`) joins three of them:

```sql
SELECT p.key AS epn, group_concat(json_extract(a.json, '$.name'), ', ') AS names
FROM synced_products p
JOIN synced_product_allergens pa ON json_extract(pa.json, '$.epn') = p.key
JOIN synced_allergens a ON a.key = json_extract(pa.json, '$.allergen')
GROUP BY p.key
```

Before it runs the query, the page checks that `ctx.data().tables()` contains all three tables. If one is missing, it shows "Allergens are not synced to this station." instead of failing. Do the same for any table the server might stop sending.

`json_extract` needs SQLite's JSON functions. The station's Support page says whether they are available. Where they are missing, the self-check of a release that uses them fails and the station rejects it.

The column is switched on by the `allergens` feature flag. To try it in dev mode, build with `-Drelease=v5`.

## Remove a synced table safely

1. Ship a module release that no longer reads the table, or that checks `tables()` as v5 does. Wait until the stations run it.
2. Then remove the line from `SyncedTables.java`, and remove the seed and admin code that uses the table. Restart the server.

The server raises the data version, and each station drops its `synced_<name>` table on the next sync. If the server goes first, a release that queries the table without checking fails as soon as the table is gone.

The server's own H2 table is not dropped. Its rows come back if the line is added again.

A kernel from this PoC needs a server from this PoC, because it rejects a snapshot that has no `tables` list. Deploy the server first.

## Create a new release profile

1. In `station-module/pom.xml`, copy the newest profile, `v7`, and change it:

   ```xml
   <profile>
     <id>v8</id>
     <activation><property><name>release</name><value>v8</value></property></activation>
     <properties>
       <release>v8</release>
       <releaseSeq>10</releaseSeq>
       <allergens>true</allergens>
       <pallets>true</pallets>
       <migrations.include>V*.sql</migrations.include>
     </properties>
   </profile>
   ```

   Set `release` in the profile, so `-Pv8` and `-Drelease=v8` both work. `releaseSeq` must be higher than every earlier release: stations ignore a release whose sequence is not higher than the one they run. Uploads take sequences too, so on a server that already has `wip-*` uploads, upload the zip under a new name instead of copying it in.
2. For a new feature flag, add a default to the `<properties>` block at the top of the pom, add it to `features` in `station-module/src/main/manifest/module.json`, and read it in `Features.java`.
3. Build it with `mvn -pl station-module -am package -DskipTests -Drelease=v8`. `scripts/build-releases.sh` picks up every profile in the pom, so it builds v8 into `server/releases/` as well. On Windows, see [Build on Windows](#build-on-windows-powershell).

## Publish work in progress to a test station

A test station is any station, real or dev, whose Setup page points at your server. The dev kernel ignores published releases, so use a real station (for example the station PC) or a kernel started without `--dev`.

1. Start your server so the station can reach it. Its admin pages, including the upload, have no authentication, so keep it on a trusted network.
2. Build, upload and publish in one command:

   ```
   mvn -pl station-module -am package -DskipTests -Drelease=v5 -Dpublish.server=http://HOST:4000
   ```

   It prints `Published release wip-v5-<date>-<time> (sequence <n>) to http://HOST:4000`, or `PUBLISH FAILED:` with the reason.
3. The station usually takes it within about 15 seconds, the same way as any release.

The server stores the upload in its releases folder as `wip-<release>-<date>-<time>.zip` and gives it the next sequence number. Every run gets a new name from the build time, because the server refuses a name that was already published, and a station never loads a name again once it failed the self-check or was rolled back. To choose the name yourself, add `-Dpublish.name=`. The `wip-*.zip` files pile up in the releases folder. Delete old ones when the server is stopped, but keep the published zip and the one with the highest sequence ([RELEASE.md](RELEASE.md#2-name-and-sequence) says why).

Because the upload has the highest sequence, the server refuses to publish an older release afterwards (for example `v5` from the Releases page): stations would ignore it. Use **Roll back to** on that row instead: it republishes the release under a new, higher sequence.

The same rule applies to the zips from `scripts/build-releases.sh`. It rebuilds v1 to v7 under the same names and sequences, so a station already on v7 ignores a rebuilt v7. Upload the new zip under a new name, such as `v8`, and the server gives it the next sequence.

The Releases page at `/admin/releases` also has an **Upload a release** form for a zip built elsewhere. If the page lists no releases, it shows the folder it reads; check the server's working directory. Zips it cannot read are listed under **Skipped files** with the reason.

## When a release is rejected

[UPDATE-FLOW.md](UPDATE-FLOW.md) describes every step a station takes with a new release, and where each can fail.

A rejected release never goes live; the station keeps running the previous one. The reason shows in these places:

- The station's Support page, under **Update history**: a `rejected` row with the reason in **Detail**. Rows that mention `(folder not deleted)` mean the kernel could not remove the unpacked copy.
- The server's Releases page, in the **Stations** table: **Module version** stays on the previous release. **Last result** shows the reason only when the download or signature check failed; a self-check rejection shows only on the station.
- `kernel.log` (in `state\` on a station, in `.station-dev/` in dev mode), and the last 200 lines of it on the Support page.
- In dev mode, **Last reload** on `/kernel/dev/hardware`.

Common reasons:

| Reason | Fix |
|---|---|
| `statement not allowed in V...sql: ...` | The migration touches something other than an `m_*` table. |
| `migration V... was already applied with a different checksum` | A migration that already ran was edited. Add a new file instead; in dev mode, delete `.station-dev`. |
| An SQL error from a migration, such as `no such table: m_print_history` | The migration expects an earlier one that this station never ran. v4 is rejected on a station that never installed v2. |
| `GET /history threw: ...` or `GET ... returned 500` | The page threw or returned an error when the kernel called it during self-check. The reason includes the exception message. |
| `forbidden calls: ...` | The module's own classes start threads, add a shutdown hook, or use `DriverManager`, `Socket` or `ServerSocket`. |

A release that goes live and then fails during the 5-minute probation is rolled back instead: Support shows `rolled_back` with the reason. A version that failed the self-check or was rolled back is never loaded again; publish a new one. A download that failed the hash or signature check is tried again on the next poll.
