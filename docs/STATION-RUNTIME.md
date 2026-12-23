# poc-live-v2: how the station runs pages, Java code and the database

When an operator opens a page, something on the station has to answer, produce the HTML, run the module's Java code and talk to the database. This page describes each of those. How a new version gets onto the station is a separate subject, covered in [UPDATE-FLOW.md](UPDATE-FLOW.md). Here the subject is a version that is already running.

## The parts

The station PC runs a single Java process, the kernel (`station-kernel.jar`). The rest lives inside that process.

```
 Edge or Chrome                     station kernel (one Java process)
┌───────────────┐  HTTP on         ┌──────────────────────────────────────────────┐
│ station pages │  127.0.0.1:4002  │ HTTP server                                  │
│ (HTML + htmx) │ ───────────────▶ │   └─ router                                  │
└───────────────┘                  │        ├─ kernel pages: Setup, Support       │
                                   │        └─ module (own classloader)           │
                                   │             page classes + templates         │
                                   │                    │ ModuleContext           │
                                   │   ┌────────────────┴───────────────┐         │
                                   │   │ database   hardware   outbox   │         │
                                   │   └────┬───────────┬──────────┬────┘         │
                                   └────────┼───────────┼──────────┼──────────────┘
                                            ▼           ▼          ▼
                                     state\kernel.db   COM / TCP   server (when online)
```

- **Kernel:** owns the HTTP server, the database, the scale and the printer. It also syncs with the server and loads modules. No operator feature is implemented in it.
- **Module:** holds the operator pages and the logic behind them (`station-module`). The kernel loads it as a set of jars at run time and is able to swap it for another without stopping.
- **Module API:** a small jar of interfaces and records (`station-module-api`). Kernel and module share nothing else. The module is meant to reach the outside world only through it; this is a rule for module code, not a sandbox (see [Security](ARCHITECTURE.md#6-security)).

Nothing else has to be installed: no web server, no application server, no database server. Apart from the kernel, the browser is the only program involved.

## Start-up

1. Windows runs `javaw.exe` with `station-kernel.jar`, or `java.exe` when the kernel is [installed as a service](OFFLINE-CLIENT-SETUP.md).
2. The kernel opens `state\kernel.db`. Any of its own tables that are missing get created.
3. The saved scale and printer settings are applied.
4. The HTTP server starts on `127.0.0.1:4002`, and Edge or Chrome is opened at that address, unless the kernel was started with `--no-browser`.
5. A background thread loads the module version that ran last from `state\modules\<version>` and runs its self-check. The browser shows a "starting" page until this is done.
6. The sync with the server begins. It repeats at the interval saved on Setup, which is 10 seconds unless changed. If automatic sync is switched off on Setup, the kernel does not contact the server until someone presses **Sync now** there.

If the station has never had a module, it shows "Waiting for first sync" until a first release arrives. If it has no server URL, the browser is sent to Setup.

## How a request is answered

Here is what happens when the operator opens the Products page:

1. `GET /products` goes from the browser to `127.0.0.1:4002`.
2. The kernel's HTTP server, which is the `HttpServer` that comes with the JDK, takes the request on a new virtual thread. The server listens on `127.0.0.1` only, so other machines cannot reach it. A request whose `Host` header is not the station's own address is refused, and so is a POST that carries another `Origin`. This keeps other websites from calling it.
3. The request becomes a `Request` record holding the method, the path, the query values, the form values and the headers.
4. The router decides by path:
   - `/setup`, `/support` and `/kernel/...` are pages of the kernel itself.
   - `/static/kernel/...` are files every page shares: the stylesheet, htmx and the reload script.
   - `/static/module/...` are files that belong to the running module.
   - Any other path is passed to the running module.
5. The module finds the handler registered for `GET /products` and calls it.
6. Through `ModuleContext` the handler reads what it needs. It fills a model, renders a template into HTML and hands back a `Response`.
7. The kernel sends that response to the browser.

A POST takes the same route with one more check at step 4. Without the kernel's token it is refused. The one exception is `/kernel/activity`, which only reports that someone is typing. Module code never deals with the token, because the script in the shared layout puts it on every form.

When a handler throws, the kernel answers "Something went wrong" with status 500. On a full page load the browser shows that text. On a request sent by htmx nothing appears, because htmx does not put error responses in the page. The stack trace goes to `state\kernel.log` and the error is counted. In the 5 minutes that follow an update, these counts decide whether the station rolls back by itself.

For a path the running module does not know, the browser is sent to the module's start page.

## How the pages are built

No JavaScript application runs on the station. Each page is HTML that Thymeleaf renders on the station itself. The server uses the same template engine.

- **Templates** sit in the module jar under `module/templates/`. Calling `Views.page("products", model)` renders `products.html` using the values in `model`.
- **Layout:** `layout.html` supplies the `<head>`, the header and the menu to every template. A page writes only what is its own.
- **Partial updates** are done with htmx. Take `<div hx-get="/fragments/weight" hx-trigger="every 1s">`. This element requests a piece of HTML from the station and puts it in place. The handler's answer comes from `Views.fragment("print", "weight", model)`, which renders a single marked block of a template. This is how the live weight, the Label list and the Print button work.
- **Static files** such as images or additional CSS and scripts are placed in the module under `module/static/`. They are served at `/static/module/<file>`.
- **Shared files** are provided by the kernel: `kernel.css`, htmx and `live-update.js`.

Every page includes `live-update.js`. Every 2 seconds it asks the kernel which module version is running, and it reloads the page when the answer changes. It puts the token on forms. It also reports to the kernel while the operator is typing, so that an update waits until they stop.

Thymeleaf and Jackson ship inside the module and are absent from the kernel. A module version carries its own copies, which leave memory when the version does.

### Where the HTML files are

You will not find loose `.html` files in the station folder, and the operator pages are not in `station-kernel` at all. Every template is packed inside a jar:

| Pages | Source folder | On the station PC |
|---|---|---|
| Operator pages: Print, Products, Labels, Print history, and the shared `layout.html` | `station-module/src/main/resources/module/templates/` | Inside `state\modules\<version>\lib\module-<version>.jar`, under `module/templates/` |
| Kernel pages: Setup, Support, Database tables, the waiting page | `station-kernel/src/main/resources/station-kernel/templates/` | Inside `station-kernel.jar`, under `station-kernel/templates/` |

The operator pages reach the station inside a release zip, which is why the station folder holds none of them until the first release has been installed. Thymeleaf reads each template straight from the jar when a page is requested. To look at one on a station, open the jar with any zip tool.

In dev mode the kernel reads the operator templates from `station-module/src/main/resources` instead, so an edit shows without rebuilding the jar.

## How the module's Java code runs

### Loading

On disk a module version is a folder with `module.json`, `lib/*.jar` and `migrations/*.sql`. For that folder the kernel builds one classloader, which follows three rules:

- The kernel supplies the classes in `com.boarshead.live.api`, the module API. Both sides therefore work with identical interfaces.
- Classes in `com.boarshead.live.kernel` are refused, so a module cannot call kernel internals by mistake.
- JDK classes come from the JDK. All other classes come from the module's own jars only, so the kernel's libraries stay invisible to it.

One classloader per version means two versions can be in memory together. The kernel relies on this to check a new version while the operator is still served by the old one, and to keep the old one at hand during probation.

### Starting

The main class is named in `module.json`. The kernel instantiates it and, over its lifetime, calls three methods:

```java
public interface StationModule {
    void start(ModuleContext ctx);              // register the pages
    SelfCheckResult selfCheck(ModuleContext ctx); // "am I able to work on this station?"
    void stop();                                 // release everything
}
```

Inside `start` the module builds its page classes, and every page class registers the paths it serves:

```java
routes.get("/products", request -> Response.html(views.page("products", model)));
routes.post("/print", this::print);
```

Registration is only possible while `start` runs. Afterwards the set of paths stays as it is until the version is unloaded.

### Running

Handlers are ordinary Java methods that receive a `Request` and return a `Response`. The station uses no Spring, no dependency injection and no annotations. Each handler executes on its request's thread. Because several requests can be served at the same moment, page classes must not store per-request state in fields.

### What the module may not do

Before a module is loaded the classes in its own jar are scanned (the libraries it bundles, such as Thymeleaf, are not). A module is rejected if it starts a thread directly, adds a shutdown hook, or uses `Socket`, `ServerSocket` or JDBC's `DriverManager`. The scan does not find everything: a thread pool or `HttpClient` passes, and module code must not use them either. This protects unloading. If a thread or an open connection survived `stop()`, the old version could never be removed from memory. Work on a timer belongs either to the page, through htmx polling, or to the kernel, which does the sync and the uploads.

## What the kernel hands the module

The module gets everything external from a single object, `ModuleContext`:

| Method | What it gives |
|---|---|
| `routes()` | Register GET and POST handlers |
| `db()` | Read and write the station database, within the rules below |
| `data()` | The synced tables: which exist, their rows as JSON, the data version |
| `hardware()` | The scale reading, the printer state, the printer's dpi and text font, and `print(zpl)`; see [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md) |
| `nextSerial()` | The next box serial, counted by the kernel in `state\kernel.db`. It starts again if that file is lost; see [Replacing a station PC](OFFLINE-CLIENT-SETUP.md#replacing-a-station-pc) |
| `outbox()` | Queue a record for the server |
| `stationId()` | This station's id from Setup |
| `moduleVersion()` | The running version, shown in the page header |
| `reportPrintFailure(reason)` | Tell the kernel a print failed (written to the kernel log, does not cause a rollback) |

The kernel opens the scale and the printer using the Setup values. The printer is either a COM port or a network printer reached over TCP, and the module sees neither: it only calls `print`. Until a version is switched in, `print` is disabled, so the self-check and smoke test that run at install time have no way to print a label.

## The database

### One file, one engine

All station data is in one SQLite file, `state\kernel.db`. The engine is the SQLite that Windows ships, `C:\Windows\System32\winsqlite3.dll`, and Java calls it directly. No driver or DLL gets installed or unpacked. The kernel opens the file in WAL mode with full sync, so it stays consistent if the power is cut.

### Three kinds of tables

| Tables | Owner | The module can | Filled by |
|---|---|---|---|
| `kernel_state`, `module_migrations`, `module_history`, `kernel_outbox` | Kernel | Not touch | The kernel |
| `synced_<name>` (products, labels, plants, allergens, ...) | Server | Read | The sync, replaced whole on each data change |
| `m_<name>` (pallets, boxes, print history, ...) | Module | Read and write | The module's own code |

Every synced table has the same two columns, `key` and `json`. A row's fields live in the JSON. The server can therefore add a field and the station needs no change. The columns of a module table are whatever its migration defines.

### How module code reads and writes

A module holds no database connection. It has two methods to call:

```java
List<Map<String, Object>> rows = ctx.db().query("SELECT serial, net_lb FROM m_box WHERE pallet_id = ?", id);
ctx.db().update("INSERT INTO m_box(pallet_id, serial, net_lb) VALUES (?, ?, ?)", id, serial, net);
```

- `query` executes a single `SELECT` (or `WITH ... SELECT`). `m_*` and `synced_*` tables can be read and joined with each other. A row is returned as a map from column name to value. For the duration of the call the connection is read-only, and a statement that attempts a write fails.
- `update` executes a single `INSERT`, `UPDATE` or `DELETE` against an `m_*` table. It runs in a transaction of its own and returns how many rows changed.
- Values go in as `?` arguments. Module code must never build them into the SQL text; the kernel cannot check that.
- If a statement mentions a kernel table or contains two statements, it is refused before SQLite sees it.

In SQL, a field of a synced row is read with `json_extract`:

```sql
SELECT p.key AS epn, json_extract(p.json, '$.description') AS description
FROM synced_products p
```

Products, labels and the station's UP can also be read without SQL. `catalog.read(ctx.data())` turns the synced JSON into the Java records `Product`, `Label` and `Plant`.

### How tables are created

A handler is not allowed to run `CREATE TABLE`. Tables come from the migration files of a release, named `migrations/V<n>__<name>.sql`. The kernel runs each file once per station, at the time the release is installed, and notes it in `module_migrations`. Migrations may touch `m_*` tables only.

### Keeping the database consistent

- An `update` is a single transaction. Either all of it happens or none.
- One lock orders all writes, whether they come from the module, from the sync or from a release being installed. Pages do not see synced tables that are partly replaced. The migrations of a release do not mix with the recording of a print.
- The migrations of a new release share one transaction with its self-check. After a failed self-check the tables are unchanged.
- Where a handler needs two writes that belong together, it should put them in an order that makes a crash between them harmless. Closing a pallet shows how. The pallet is first queued for upload and only then marked closed. Since the server stores each pallet once, doing the step again after a crash causes no harm.

### Looking at the data

Support links to **Database tables** (`/support/db`). That page lists each table with its row count and displays the first 200 rows of any of them. It is read-only. Because it is a kernel page, it is available even with no module running. It has no password and shows the kernel's own tables too.

## A full example: one printed box

1. **Print** is clicked, and the browser posts the form to `/print`.
2. After checking the token, the kernel gives the request to the module's handler.
3. The handler takes the product and the label from the synced tables and the weight from `ctx.hardware().scale()`.
4. `ctx.nextSerial()` returns the next serial from the kernel.
5. The handler builds the ZPL and passes it to `ctx.hardware().print(zpl)`. The kernel sends it to the printer, over the COM port or over TCP for a network printer.
6. `ctx.db().update(...)` stores the box in `m_box`.
7. The handler renders the print area with the result and returns it. htmx places it in the page, and the page is not fully reloaded.

Printing the pallet label adds a call to `ctx.outbox().add("pallet", sscc, json)`. The record is kept in `kernel_outbox`, and the kernel delivers it to the server at its next sync, which may be immediately or after the network returns.

The server takes no part in any of these steps. Offline, the station prints in exactly the same way.

## Where each part is in the code

| Part | Location |
|---|---|
| Process start | `station-kernel/.../KernelApp.java` |
| HTTP server and request checks | `station-kernel/.../web/KernelServer.java`, `RequestGuard.java` |
| Router and kernel pages | `station-kernel/.../web/Router.java`, `SetupPage.java`, `SupportPage.java` |
| Module loading and page calls | `station-kernel/.../module/Generation.java`, `FilteringChildFirstClassLoader.java` |
| What the module is handed | `station-kernel/.../module/KernelModuleContext.java` |
| Database | `station-kernel/.../db/KernelDb.java`, `NativeSqlite.java`, `StationLock.java` |
| Scale and printer | `station-kernel/.../hardware/` |
| The shared interfaces | `station-module-api/.../api/` |
| Module entry point | `station-module/.../StationModuleImpl.java` |
| Pages and templates | `station-module/.../pages/`, `station-module/src/main/resources/module/templates/` |
| Template rendering | `station-module/.../Views.java` |
| Migrations | `station-module/migrations/` |

To add a page or a table, follow [DEVELOPER.md](DEVELOPER.md#add-a-page-to-the-station-only-todays-boxes).
