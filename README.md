# poc-live-v2

A labeling station that takes new pages, Java code, tables and data from a server while it runs, with no restart and nothing for the operator to do. A release that fails its checks never goes live. A release that fails after going live rolls back by itself.

This is the second round of `poc-live-update`. It adds a dev mode with simulated hardware, one-step publishing from Maven, generic synced tables (allergens as the example), and a station that starts from a typed `javaw` command instead of a script.

- Daily development loop: [docs/DEVELOPER.md](docs/DEVELOPER.md)
- Two-machine Windows test: [docs/TEST.md](docs/TEST.md)
- How the station runs pages, Java code and the database: [docs/STATION-RUNTIME.md](docs/STATION-RUNTIME.md)
- How a station downloads, checks and switches to a new version: [docs/UPDATE-FLOW.md](docs/UPDATE-FLOW.md)
- Can the weight station mockup be built on this stack: [docs/WEIGHT-STATION-UI.md](docs/WEIGHT-STATION-UI.md)
- GS1-128 barcodes and GS1 DataMatrix on the Zebra printer: [docs/BARCODES.md](docs/BARCODES.md)
- Images on labels, such as the USDA mark: [docs/LABEL-IMAGES.md](docs/LABEL-IMAGES.md)
- Design: [docs/design.md](docs/design.md)
- Build plan of the earlier PoC, kept for history: [docs/plan.md](docs/plan.md)

## Folders

| Folder | What it is |
|---|---|
| `station-module-api/` | The contract between the kernel and a module (`StationModule`, `ModuleContext`, `SyncedData`, `Db`, `Hardware`). |
| `station-kernel/` | The station program: HTTP on `127.0.0.1:4002`, SQLite, sync, COM scale and printer, module loader, probation and rollback, Setup, Support and Database pages, dev mode. |
| `station-module/` | The operator pages (Print with pallets, Products, Labels, Print history). One source tree builds eight releases. |
| `server/` | Spring Boot server on port 4000: products, labels, allergens, the label designer, releases, and the signed sync API. |
| `scripts/` | `build-releases.sh`, `package-dist.sh` and `Publish.java` (used by the one-step publish). |
| `dist/` | `server-dist.zip` and `station-dist.zip`, written by `scripts/package-dist.sh`. |

## Quick start for a developer (Mac, IntelliJ)

Java 25 and Maven 3.9 are needed. The first build needs network access, because Maven downloads `exec-maven-plugin`. To run without IntelliJ, see [Run from a terminal](docs/DEVELOPER.md#run-from-a-terminal) or [Run from VS Code](docs/DEVELOPER.md#run-from-vs-code).

1. Open `pom.xml` in this folder as a project in IntelliJ, with a Java 25 JDK as the project SDK.
2. Build the module once, so the dev kernel has something to load, and build the release zips the server lists:

   ```
   mvn -pl station-module -am package -DskipTests
   scripts/build-releases.sh
   ```

3. Add an **Application** run configuration for the server:

   | Field | Value |
   |---|---|
   | Module | `server` |
   | Main class | `com.boarshead.live.server.ServerApplication` |
   | Program arguments | (none) |
   | VM options | (none) |
   | Working directory | the `server` folder of this project |

   The working directory matters. The server finds `keys/`, `releases/` and its H2 database `server-data.mv.db` relative to it. In any other folder it starts with no releases and no signing key.

4. Add an **Application** run configuration for the kernel in dev mode:

   | Field | Value |
   |---|---|
   | Module | `station-kernel` |
   | Main class | `com.boarshead.live.kernel.KernelApp` |
   | Program arguments | `--dev` |
   | VM options | `--enable-native-access=ALL-UNNAMED` |
   | Working directory | this project folder (`poc-live-v2`) |

5. Run the server, then the kernel. Open:
   - `http://127.0.0.1:4002` for the station pages;
   - `http://127.0.0.1:4002/kernel/dev/hardware` for the simulated scale and printer and the **Reload module** button;
   - `http://localhost:4000/admin/products` for the server's admin pages.

In dev mode the kernel loads the module from `station-module/target/module-dir`, reads templates and static files from `station-module/src/main/resources`, fills Setup with `http://127.0.0.1:4000` and station id `1`, and keeps its database in `.station-dev/`. It reloads the module by itself a few seconds after a rebuild. It still syncs data from the server, but it ignores releases published there. [docs/DEVELOPER.md](docs/DEVELOPER.md) has the details.

## Build and release commands

| Command | Writes |
|---|---|
| `mvn -pl station-module -am package -DskipTests` | `station-module/target/releases/v1.zip` and the folder `station-module/target/module-dir/` |
| `mvn -pl station-module -am package -DskipTests -Drelease=v5` | the same for release v5 (`v5.zip`) |
| `scripts/build-releases.sh` | all eight zips into `server/releases/`, the folder the server lists |
| `mvn verify` | unit tests, then `EndToEndIT`; run `scripts/build-releases.sh` first |
| `scripts/package-dist.sh` | `dist/server-dist.zip` and `dist/station-dist.zip` |

Only `scripts/build-releases.sh` writes into `server/releases/`. A plain `mvn package` does not.

The releases, all built from `station-module/`:

| Release | Sequence | Change |
|---|---|---|
| `v1` (default) | 1 | Print, Products and Labels pages |
| `v2-bad-check` | 2 | Like v2, but the Print history page throws, so self-check rejects it |
| `v2-bad-runtime` | 3 | Like v2, but every print fails, so probation rolls it back |
| `v2` | 4 | Adds the Print history page and table `m_print_history` |
| `v3` | 5 | Removes the Print history page; the table stays |
| `v4` | 6 | Drops `m_print_history` |
| `v5` | 7 | Adds an Allergens column to Products, read from synced tables with a SQL JOIN |
| `v6` | 8 | Adds pallets: box labels collect on an open pallet, and the pallet label closes it and uploads it to the server |
| `v7` | 9 | Same as v6, with the 2D item on labels printed as a GS1 DataMatrix that holds the barcode data, and uploaded images such as the USDA mark printed on labels |

Pick a release with `-Drelease=<name>`. That sets the zip name, the version in `module.json` and the profile. `-Pv2` to `-Pv7` also work on their own.

Each station belongs to one UP, chosen on its Setup page next to the scale and printer. The server sends a station only the products packed at its UP (with that UP's own values where the product page sets them) and the labels assigned to it. A station without a UP does not sync. v6 needs the kernel from this build, because older kernels have no upload queue.

To build a release and publish it to a running server in one step:

```
mvn -pl station-module -am package -DskipTests -Drelease=v5 -Dpublish.server=http://HOST:4000
```

The server stores it as `wip-v5-<date>-<time>`, gives it the next release sequence, and publishes it. Every station whose Setup points at that server takes it as an upgrade. Each run gets a new name, because a station does not take the same name twice. See [docs/DEVELOPER.md](docs/DEVELOPER.md#publish-work-in-progress-to-a-test-station).

The admin endpoints, including the upload, have no authentication. Run the server only on a trusted network.

## Run on Windows

No `.bat` or `.ps1` files are used. See [docs/TEST.md](docs/TEST.md). In short:

- Laptop: run the server from IntelliJ as above, or unzip `server-dist.zip`, add a Temurin 25 JRE, and type `java -jar server.jar` in the `poc-live-v2-server` folder.
- Station PC: unzip `station-dist.zip` to `C:\`, add a Temurin 25 JRE as `C:\StationKernel\jre`, and type:

  ```
  C:\StationKernel\jre\bin\javaw.exe --enable-native-access=ALL-UNNAMED -Dstation.home=C:\StationKernel -jar C:\StationKernel\station-kernel.jar
  ```

  The kernel opens Edge, or Chrome if Edge is not installed, and writes `C:\StationKernel\state\kernel.log`. The pages do not work in Internet Explorer.

There are no configuration files on the station. Everything is typed on the Setup page and stored in the station's SQLite database. The station uses the SQLite that comes with Windows (`System32\winsqlite3.dll`) through Java's FFM API, so nothing is installed and no DLL is unpacked. The server uses H2.
