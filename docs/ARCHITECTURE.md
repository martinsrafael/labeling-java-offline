# Technical architecture

This page shows the parts of the solution, how they connect and how each connection is protected. It does not describe labeling rules or what each screen is for.

The big picture shows the solution as it will run in production. In the other diagrams, a solid box or arrow is **built**. A dashed one marked "planned" is **not built yet**. The planned items come from the weight station mockup, [design.md](design.md) and decisions made on 2026-12-22 and 2026-12-23.

1. [Big picture](#1-big-picture)
2. [The four Maven modules](#2-the-four-maven-modules)
3. [Inside the station](#3-inside-the-station)
4. [How the parts integrate](#4-how-the-parts-integrate)
5. [How a new version goes live](#5-how-a-new-version-goes-live)
6. [Security](#6-security)
7. [Built and planned](#7-built-and-planned)

"Module" has two meanings here. A Maven module is a folder in this repository. The station module is the zip of pages, Java code and SQL that the server sends to stations.

## 1. Big picture

```mermaid
flowchart LR
  STAFF(["Office staff"])
  OPER(["Operator"])

  subgraph SRVPC["Server"]
    SERVER["server<br/>Spring Boot<br/>admin pages and sync API"]
    ORACLE[("Oracle database")]
    REL[("releases, module zips<br/>secure folder")]
    KEY["Ed25519 private key"]
  end

  subgraph STPC["Station Kernel"]
    EDGE["Edge or Chrome"]
    KERNEL["station-kernel<br/>127.0.0.1:4002"]
    MODULE["station module<br/>loaded inside the kernel"]
    SQLITE[("SQLite<br/>state/kernel.db")]
  end

  SCALE["Scale"]
  PRINTER["Zebra printer"]

  STAFF -->|"HTTPS, custom domain"| SERVER
  SERVER --> ORACLE
  SERVER --> REL
  SERVER --> KEY
  OPER --> EDGE
  EDGE -->|"HTTP on this PC only"| KERNEL
  KERNEL --- MODULE
  KERNEL --> SQLITE
  KERNEL -->|"HTTPS, the station always calls"| SERVER
  SCALE -->|"COM port"| KERNEL
  KERNEL -->|"COM port or TCP 9100"| PRINTER
```

Oracle, HTTPS, the custom domain and the secure release folder are not built yet. The current server uses an H2 file and plain HTTP on port 4000.

The server never opens a connection to a station. Every exchange starts at the station, so a station PC needs no inbound firewall rule.

The operator's pages use only what is on the station PC and its printer. When the server is off or the network is down, the station keeps working from its own database and holds its uploads until the server answers.

## 2. The four Maven modules

```mermaid
flowchart TB
  API["station-module-api<br/>the contract: interfaces and records"]
  MOD["station-module<br/>pages, Java code, SQL migrations"]
  KER["station-kernel<br/>the program installed on the station"]
  SRV["server<br/>admin pages and sync API"]

  MOD -->|"compiles against"| API
  KER -->|"contains"| API
  KER -.->|"tests only"| SRV
  MOD ==>|"build writes a release zip"| SRV
  SRV ==>|"signed zip, over the network"| KER
```

Thin arrows are Maven dependencies, and the dotted one applies to tests only. Thick arrows are the path of a release. The kernel and the station module do not depend on each other. Both depend on `station-module-api`, so the module can change without a new kernel, unless it needs something the contract does not have yet.

| Maven module | Responsibility | Where it runs | How it is updated |
|---|---|---|---|
| `station-module-api` | The contract: `StationModule`, `ModuleContext`, `Db`, `SyncedData`, `Hardware`, `Outbox`, `Routes` | Inside the kernel jar | With the kernel, by hand |
| `station-kernel` | HTTP server, database, devices, sync, module loading, Setup and Support pages | Station PC | By hand, see [OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md) |
| `station-module` | Operator pages, the ZPL renderer and the module's own tables | Inside the running kernel | By publishing a release on the server |
| `server` | Master data, releases, signing and the sync API | Server machine | By hand |

`server` and `station-module` each have their own copy of the label classes (`Label`, `LabelItem`, `LabelSpec`, `LabelData`, `LabelDataFactory`, `Zpl` and others). Several of the copies already differ. A change to the label JSON format has to be made in both.

## 3. Inside the station

```mermaid
flowchart TB
  BROWSER["Edge or Chrome"]

  subgraph PROC["station kernel, one Java process"]
    GUARD["RequestGuard<br/>checks Host and Origin"]
    ROUTER["Router<br/>checks the CSRF token"]
    KPAGES["Kernel pages<br/>Setup, Support, Database"]

    subgraph LOADER["Station module, own classloader"]
      PAGES["Page handlers and templates"]
      RENDER["LabelRenderer<br/>writes ZPL"]
    end

    CTX["ModuleContext<br/>the contract the module calls"]
    DB["KernelDb and StationLock<br/>one writer at a time"]
    HW["HardwareService"]
    OUTBOX["KernelOutbox"]
    SYNC["SyncClient and Verifier"]
    UPD["ModuleUpdater and Probation"]
  end

  FILE[("state/kernel.db")]
  SCALE["Scale"]
  PRINTER["Printer"]
  SERVER["server"]

  BROWSER --> GUARD --> ROUTER
  ROUTER --> KPAGES
  ROUTER --> PAGES
  KPAGES --> DB
  KPAGES --> HW
  KPAGES -->|"Sync now"| SYNC
  PAGES --> RENDER
  PAGES --> CTX
  CTX --> DB
  CTX --> HW
  CTX --> OUTBOX
  OUTBOX --> DB
  DB --> FILE
  SCALE --> HW
  HW --> PRINTER
  SYNC --> OUTBOX
  SYNC -->|"synced tables"| DB
  SYNC -->|"verified zip"| UPD
  UPD -->|"loads and switches"| LOADER
  UPD -->|"runs migrations"| DB
  SYNC <--> SERVER
```

The kernel hands the module a `ModuleContext`, and the module uses it to reach the database, the devices and the upload queue. The tables have three owners:

| Tables | Owner | The module can |
|---|---|---|
| `kernel_state`, `kernel_outbox`, `module_migrations`, `module_history` | Kernel | Not touch them |
| `synced_*` | Server | Read |
| `m_*` | Station module | Read and write |

These limits apply to SQL sent through `ctx.db()`. [Security](#what-protects-each-part-today) says what they do not stop.

Setup and Support belong to the kernel, so they still open when no module is loaded. [STATION-RUNTIME.md](STATION-RUNTIME.md) describes the running station in detail. [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md) cover the devices.

## 4. How the parts integrate

### Browser, kernel, module and devices

```mermaid
sequenceDiagram
  participant B as Edge
  participant K as Kernel
  participant M as Station module
  participant D as SQLite
  participant P as Printer

  B->>K: POST with CSRF token
  K->>K: Check Host, Origin and token
  K->>M: Call the handler for this path
  M->>K: ctx.data() and ctx.db().query()
  K->>D: Read
  D-->>K: Rows
  K-->>M: Rows
  M->>K: ctx.hardware().print(zpl)
  K->>P: Send over COM or TCP
  M->>K: ctx.db().update()
  K->>D: Write in one transaction
  M-->>K: HTML fragment
  K-->>B: htmx puts it in the page
```

The server takes no part in a request for an operator page. Only a print to a network printer waits for the network. Setup is different: it asks the server for the list of UPs (`GET /sync/ups`) each time it is shown, and **Test connection** and **Sync now** also wait for the server.

### Station and server

```mermaid
sequenceDiagram
  participant K as Kernel
  participant S as Server

  loop Every 10 s by default, or Sync now
    K->>S: GET /sync/manifest
    S-->>K: Data and release versions, hashes, signatures
    opt Data version changed
      K->>S: GET /sync/data
      S-->>K: Snapshot for this station's UP
      K->>K: Verify, then replace the synced tables
    end
    opt Newer release
      K->>S: GET /sync/module/{version}
      S-->>K: Module zip
      K->>K: Verify, then hand to the updater
    end
    opt Records waiting
      K->>S: POST /sync/outbox
      S-->>K: Accepted and rejected ids
    end
    K->>S: POST /sync/status, if the server answered
  end
```

| Data | Direction | Format | Stored on the station as |
|---|---|---|---|
| Master data | Server to station | Signed JSON snapshot, limited to the station's UP | `synced_*` tables, replaced whole in one transaction |
| Releases | Server to station | Signed zip | A folder under `state\modules` |
| Station records | Station to server | JSON, up to 50 records a request | `kernel_outbox`, until the server answers |
| Status | Station to server | JSON | Not stored |

The server keeps each record once by kind and id, so a record sent twice after a lost reply is not duplicated. The first one stored wins. A later record with the same kind and id is answered as accepted and dropped.

The station refuses a snapshot over 20 MB and a release over 50 MB. The server sets no limit on what it receives.

## 5. How a new version goes live

```mermaid
flowchart TB
  PUB["Staff publish a release"] --> POLL["Station polls and downloads the zip"]
  POLL --> VER{"Hash, signature and<br/>module.json correct?"}
  VER -->|"no"| REJ["Rejected<br/>current version keeps running"]
  VER -->|"yes"| LOAD["Unpack and load next to<br/>the current version"]
  LOAD --> CHECK{"Code scan, migrations, self-check<br/>and page test pass?"}
  CHECK -->|"no"| REJ
  CHECK -->|"yes"| WAIT["Wait until nothing is printing<br/>and the operator pauses"]
  WAIT --> SWITCH["Switch, open pages reload"]
  SWITCH --> PROB{"5 minutes without trouble?"}
  PROB -->|"no"| BACK["Roll back to the previous version"]
  PROB -->|"yes"| DONE["Remove the previous version"]
```

There is no restart and the operator does nothing. The kernel jar does not update this way. [UPDATE-FLOW.md](UPDATE-FLOW.md) has every step, its limits and what happens if the PC restarts halfway.

### Rules the solution follows

| Rule | How it holds today |
|---|---|
| A release goes to one station first, and to the others after the automation team has checked it there | Not built: publishing reaches every station that points at the server. Until then, use a test server with one station |
| A box label prints by itself when the weight is stable | Not built: the operator presses Print |
| The operator always works on a stable release | A release that fails its checks never goes live, and the current version keeps running. A release that fails after going live is rolled back to the previous one by the station itself |
| The kernel is updated by hand only | Sync carries data and station module releases. It has no path for a kernel jar, so nothing published on the server can change the kernel |
| A failed print is always shown to the operator | Built for printer failures: the page says "Print didn't go through, press Print again". An error in the page's own code shows nothing, because htmx ignores the error answer. That case still has to be built |

The stable release rule has one limit. A fault that the checks miss reaches the operator until the station rolls back, which takes 5 errors within 60 seconds or a failed self-check. Testing each release on a test station first keeps that rare. The station cannot tell that a label has wrong content, so someone has to check printed labels there; see [RELEASE.md](RELEASE.md#3-publish-to-a-test-server-first).

## 6. Security

```mermaid
flowchart LR
  STAFF(["Office staff"])

  subgraph Z1["Zone 1: server machine"]
    ADMIN["Admin pages and release upload<br/>NO LOGIN"]
    SYNCAPI["Sync API<br/>checks the shared secret"]
    SIGN["Signer<br/>Ed25519 private key"]
  end

  subgraph Z2["Zone 2: station PC"]
    VERIFY["Verifier<br/>public key inside the kernel jar"]
    WEB["Station pages<br/>127.0.0.1 only, Host, Origin, CSRF"]
    SETUP["Setup page<br/>NO PASSWORD"]
    SUPPORT["Support and Database pages<br/>open by decision"]
    STATE[("state folder<br/>locked by hand with icacls")]
  end

  ENTRA["Entra ID<br/>planned"]
  PWD["Admin password<br/>planned"]
  OPER(["Operator"])

  STAFF -->|"HTTP"| ADMIN
  ADMIN -.->|"planned: Microsoft SSO"| ENTRA
  ADMIN -->|"data and published release"| SYNCAPI
  SYNCAPI -->|"asks for a signature"| SIGN
  SYNCAPI <-->|"HTTP: station sends the shared secret,<br/>server returns signed data and releases"| VERIFY
  VERIFY -->|"only if valid"| STATE
  OPER --> WEB
  WEB --> SETUP
  SETUP --> STATE
  WEB --> SUPPORT
  SUPPORT -->|"shows every table"| STATE
  PWD -.->|"planned"| SETUP
  VERIFY -.->|"planned: get a token"| ENTRA
  SYNCAPI -.->|"planned: check the token"| ENTRA

  classDef gap stroke:#c0392b,stroke-width:3px
  classDef planned stroke-dasharray: 5 5
  class ADMIN,SETUP gap
  class ENTRA,PWD planned
```

Red borders mark places with no access control today that need it. The server signs at the moment a station asks, so its signature proves which server sent a release, not who built or approved it.

### What protects each part today

| Part | Protection | Where |
|---|---|---|
| Station pages | Listen on `127.0.0.1`, so other PCs cannot reach them. Requests with another `Host` are refused, and so are POSTs with another `Origin` or without the CSRF token. `/kernel/activity` needs no token; it only reports that someone is typing. A request body may be 1 MB at most | `KernelServer`, `RequestGuard`, `Router` |
| Sync API | Every `/sync/**` address needs the shared secret and a station id that is not blank | `StationAuth` |
| Releases and data | SHA-256 and an Ed25519 signature are checked before anything is unpacked or applied | `Verifier`, `SyncClient` |
| Downgrades | A release with an equal or lower sequence is skipped. Data has no such check: any other version for the station's UP is applied | `SyncClient` |
| Unpacking | An entry that would land outside the module folder rejects the release | `ModuleUpdater` |
| Module code | Kernel classes are hidden from it. Its own jar is rejected if it starts a thread directly, adds a shutdown hook, or uses `Socket`, `ServerSocket` or `DriverManager` | `FilteringChildFirstClassLoader`, `BytecodeScanner` |
| Module SQL | One statement per call, writes on `m_*` only, reads on a read-only connection, kernel tables refused by name | `KernelModuleContext`, `NativeSqlite` |
| Station files | Only SYSTEM and Administrators can open the folder, once step 1 of the setup guide is done. Nothing in it is encrypted | [OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md) |

The code scan exists so that an old version can be unloaded cleanly. It is not a sandbox. It does not look at the libraries in the zip, and it does not look for file access, other programs being started, native calls, reflection, thread pools or other network classes such as `HttpClient`. The hidden kernel classes and the SQL rules stop mistakes in the same way, not hostile code. A signed module runs with the same Windows rights as the kernel, which is `LocalSystem` when the setup guide is followed. The signature is what keeps hostile code off a station, so the private key and the release upload need the strongest protection.

The CSRF token stops other websites from posting to the station. It does not identify a person or a program: `/kernel/version` gives it to anything on the PC that asks.

Every address on the server outside `/sync/**` is open: the admin pages, the release upload, and the designer's `/products`, `/labels` and `/label-sizes`. The server listens on all network interfaces (`server.address=0.0.0.0`).

`kernel.log` holds errors, stack traces and request addresses. No code writes the shared secret or the CSRF token to it. Its last 200 lines show on Support, which is open.

### Gaps to close before production

[PRODUCTION-SECURITY.md](PRODUCTION-SECURITY.md) covers what production needs beyond this table: key handling, HTTPS certificates, the station PC, backups, and what to do after a theft or a leak.

| Gap | What can happen | Fix | State |
|---|---|---|---|
| The labeling portal (admin pages and release upload) has no login | Anyone who can reach port 4000 can change data and publish code, and the server signs it for every station | Microsoft SSO through Entra ID. Two roles for releases: one to publish to the first station, one to enable for all | Decided, not built |
| The private key is in git, in `server/keys/` and inside `dist/server-dist.zip` | Anyone with the repository can sign a release that stations accept | One key pair per environment, with the private keys kept out of git and out of the zip. The current key stays in the git history, so it is for development only | Decided, not built |
| One shared secret, fixed in the code and in git. The server takes the station id from a header (records) or the request body (status) and checks neither | A program that knows it can read any UP's data, download any release, and send records or status as any station. A false record that arrives first blocks the real one with the same kind and id | Entra ID sign-in, with a client id and secret for each station. The server must also tie the station id to that sign-in | Decided, not built |
| Plain HTTP between station and server | Traffic and the shared secret can be read and changed on the network. Changed data or code fails the signature check, but an older signed snapshot could be replayed and updates could be held back | HTTPS, with certificates issued and renewed by IT | Decided, not built |
| Setup has no password | Anyone at the station can change the device settings or the server URL. A station pointed at another server sends it the shared secret and the waiting records, and deletes those records 7 days after that server accepts them | Local admin password, created by IT when they configure the station. The kernel has to check it on `/setup`, `/setup/test` and `/setup/sync`. It also covers changing the tare and the establishment | Decided, not built |
| Support's Database page and ZPL box are open | Anyone at the station can read the station's data or send any ZPL to the printer | None. The admin password does not cover Support | Accepted on 2026-12-22 |
| Support's Database page shows every table, `kernel_state` included | Nothing secret is stored there today. The planned client secret and password hash would be shown to anyone at the station | Keep them out of that page, or out of the database, when they are built | Decided, not built |
| The server's forms have no CSRF protection | A website open in a staff member's browser could make that browser change data or publish a release. SSO alone does not stop this | CSRF tokens on the server, added with SSO | Decided, not built |
| Publishing leaves no record of who did it | After a bad release, nobody can tell who published it. Only the upload is logged, with no user | Log the signed-in user on publish and roll back | Decided, not built |
| The server signs whatever zip is in `releases/` | Anyone who can write to that folder can replace the published release. `server-data.mv.db` has no password either | Keep the releases in a secure folder that only the server can access. Oracle replaces the database file | Decided, not built |
| The server does not limit the size of uploads or records | One very large request can use up its memory and stop syncing for every station | Set size limits | Decided, not built |
| The setup guide runs the kernel as `LocalSystem` | A bad release, or a stolen signing key, gives full control of the station PC | A service account with rights only to the station folder and the devices | Decided, not built |
| A module is verified when it is downloaded, not when the kernel starts again | Anyone who can write to `state\modules` can change the code that runs after a restart. The quick start in the README and [TEST.md](TEST.md) uses `C:\StationKernel` and does not lock it | Follow step 1 of the setup guide, and check the signature again at every start | Decided, not built |
| Other programs on the station PC can call the pages | Any program there can read the CSRF token and act as the operator | Allow only approved programs on the PC. The Setup password will cover Setup | Decided, not set up |
| The installed kernel accepts `--dev` | Someone who can change its start command can load a module with no signature | Remove dev mode from the station build | Decided, not built |
| A network printer takes ZPL over plain TCP with no sign-in | Anyone on that network can print to it or read the labels sent to it | Limit who can reach port 9100 | Decided, not set up |
| Pallet numbers come from the station id and a counter kept on the PC | A replaced PC that keeps its station id repeats numbers, and the server drops the new records without an error. The counter part has six digits and is shared with box serials, so numbers also repeat after a million | Follow [Replacing a station PC](OFFLINE-CLIENT-SETUP.md#replacing-a-station-pc). The server should report a second record with the same number and different content | Decided, not built |
| Java, the kernel and its libraries are updated by hand | A security fix waits for a visit to each station | Kernel updates stay manual by decision. IT keeps an update schedule for them, for Java and for Windows | Decided: IT keeps the schedule |

Until these are closed, run the server on a trusted network only, on a machine that is not used for browsing.

### Who signs in, and where

Microsoft SSO is for the labeling portal only. Nobody signs in to Microsoft at a station.

| Who | Sign-in | Protects |
|---|---|---|
| Staff in the labeling portal | Microsoft SSO in the browser | Every address on the server except `/sync/**`, including the release upload |
| The station program itself | Its own client id and secret, different on every station, typed by IT on Setup and changed there later. No person is involved | `/sync/**` |
| The station's admin, named by leadership, and IT | Local admin password, created by IT when they configure the station | Setup, and changing the tare or the establishment |
| Operators at the station | None | The operator pages and Support are open to anyone at the station |

The local admin is an administrator of the station program. It is not a Windows account. The password is checked on the station, so it works offline. Only a hash of it should be stored. If it is forgotten, the admin resets it with IT's help, through the MFA between the station and the labeling portal: the station shows a code, and the portal answers with a one-time reset code. The code works once, on that station only, for 15 minutes, and five wrong tries lock it for 15 minutes.

The sync API must stay outside the SSO redirect. A station has no browser session, so a redirect to the Microsoft login page would stop its sync. The one-step publish from Maven has the same problem: it posts to `/admin/releases/upload` with no browser and will need a token of its own.

### One signing key per environment

Each environment has its own Ed25519 key pair. A release signed in development is then refused by a production station.

| Part | Today | Needed |
|---|---|---|
| Server | Reads the private key from the path in `app.signing.private-key`, so each environment can already point to its own file | Put the key there from a secret store |
| Kernel | One public key fixed in the source, inside the jar | A build option that picks the environment's public key and its standby key, so each environment has its own kernel jar |
| `scripts/package-dist.sh` | Copies the private key into `server-dist.zip` | Leave the private key out |

A station trusts only the keys in its kernel jar. Today that is one key. In production it is the main key and a standby key, so the server can change to the standby with no station visit. Moving a station to another environment, or removing an old key, means installing another kernel by hand.

## 7. Built and planned

| Area | Built | Planned |
|---|---|---|
| Staff sign-in to the labeling portal | None | Microsoft SSO |
| Signing key | One key, in git | One key pair per environment |
| Station sign-in to the server | Shared secret | Entra ID with a client id and secret for each station, secret stored encrypted |
| Setup access, tare and establishment changes | Open | Local admin password created by IT, with a reset code from the labeling portal |
| Printing a box label | The operator presses Print | Always automatic, once the weight is stable |
| Publishing a release | Reaches every station at once | One station first, then all |
| Server hosting | A PC, for tests | The Kubernetes cluster already in use |
| Operator access | No login | No change |
| Transport | HTTP, port 4000 | HTTPS, with a custom domain for the server |
| Server database | H2 file | Oracle |
| Release storage | A folder next to the server jar | A secure folder that only the server can access |
| Printer connection | COM or IP, 203 or 300 dpi | 600 dpi |
| Start with Windows | WinSW steps written, not tried on a station | Test on a station PC |
| Kernel updates | By hand | No change, by decision |
| Signing key replacement | A new kernel on every station | A standby key already in every kernel |
| Kernel account on the station | `LocalSystem` | A service account with rights only to the station folder and the devices |
| Release signature check | At download | At download and at every start |
| Station disk | Not encrypted by the solution | BitLocker |
