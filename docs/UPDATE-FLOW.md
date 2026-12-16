# poc-live-v2: how a station takes a new version

Once a release is published on the server, the station kernel carries it through nine steps, ending when the old version has been removed. This page walks through them. A "version" means a module release: one zip holding the operator pages, the Java code behind them and their migrations. The kernel jar is a different thing. It is installed a single time and does not update through this process.

For what a version does once it is running, see [STATION-RUNTIME.md](STATION-RUNTIME.md).

During steps 1 to 5 the operator carries on with the current version. The first thing they could notice happens at step 6.

```
server: Publish
      |
1. poll the manifest      every 10 s by default, or on Sync now
2. download the zip       to state\downloads
3. verify                 hash, signature, module.json
4. unpack and load        to state\modules\<version>, isolated classloader, code scan
5. migrate and self-check one transaction; any failure = rejected, nothing changed
6. wait for a quiet moment, then switch
7. open pages reload themselves
8. probation, 5 minutes   trouble = automatic rollback
9. retire the old version
```

## 1. Poll

The kernel requests `/sync/manifest` from the server on a timer, sending the station id, the shared secret and the station's UP. The reply describes the published release by version, release sequence, SHA-256 and signature.

A download follows only when three conditions are met:

- The release sequence is above the one the station runs. An equal or lower sequence is skipped, which rules out an accidental downgrade.
- The station's bad list does not contain the version. That list holds versions that failed self-check or were rolled back.
- The kernel has not taken this same version since it started.

When the server cannot be reached, the station is marked offline and goes on with what it has. The next attempt comes one interval later.

The interval is a station setting. Setup has a **Sync** section with a checkbox for automatic sync and the interval, which is 10 seconds by default and can go from 5 seconds to 7 days. With automatic sync off, the station asks the server only when someone presses **Sync now** on Setup. The button works with automatic sync on as well.

A long interval, or automatic sync off, delays everything the poll carries. A published release, a data change and a closed pallet waiting to upload all wait for the next sync. Steps 2 to 9 do not change. A release found by **Sync now** is checked, switched and put on probation like any other.

## 2. Download

`/sync/module/<version>` is saved as `state\downloads\<version>.zip.part`. A download may be at most 50 MB and take at most 60 seconds. One that is too big or stalls is discarded, and a later poll tries again.

If the version name is unsafe as a folder name, the release is rejected and nothing is downloaded.

## 3. Verify

Nothing is unpacked until the downloaded bytes pass three checks:

1. The SHA-256 of the bytes is the one given in the manifest.
2. The manifest's Ed25519 signature is valid for those bytes. The kernel checks it with a public key compiled into it, so a station only accepts releases from a server that has the private key.
3. `module.json` inside the zip carries the same version and release sequence as the manifest.

A failed check deletes the `.part` file. Support gets a `rejected` row with the reason, and the server's Releases page reports it as that station's last result. The bad list is left alone in this case. Later polls download the release again, so a transfer that was corrupted on the way repairs itself.

When all three checks pass, the file is renamed to `<version>.zip`.

## 4. Unpack and load

1. `module.json` must state the `apiVersion` this kernel supports, which is `1`.
2. The kernel unpacks the zip into `state\modules\<version>\`. If any entry would be written outside that folder, the release is rejected.
3. The jars are loaded by a classloader of their own. It is separate from the kernel's and from the one the running version uses.
4. The module's class files are scanned. Starting a thread, adding a shutdown hook, or using `DriverManager`, `Socket` or `ServerSocket` gets the module rejected with `forbidden calls: ...`.

## 5. Migrate and self-check

All of this step happens in a single database transaction. The running version is kept away from the database for the short time it takes.

1. **Migrations.** The kernel runs, in order, every `migrations/V<n>__*.sql` file this station has not run. Statements may only touch `m_*` tables. Files that ran before are skipped. A file whose name ran before but whose content has changed rejects the release.
2. **Start.** The module's `start()` is called. It registers its pages, which the browser cannot reach yet.
3. **Self-check.** The module's `selfCheck()` is called.
4. **Smoke test.** Every GET page the module registered is called in-process. The kernel expects status 200 and a body that is not empty from each.

When all four succeed the transaction commits, and Support shows `installed <version>`. The version is now staged, meaning it is loaded and migrated and is waiting its turn.

A failure anywhere in step 4 or 5 has these effects:

- The transaction rolls back and the database is as it was.
- The module is stopped and unloaded. Its folder is deleted.
- Support shows a `rejected` row with the reason.
- The version is added to the bad list. This station will not try it again.

None of this is visible to the operator. The fix is a new release with a higher sequence.

When a newer release shows up while another is staged, it takes the staged one's place, and Support records `superseded`.

## 6. Switch

Once a second the kernel looks at three things, and it switches when all are true:

- No print is running.
- No earlier release is in probation.
- Five seconds have passed since anyone typed or clicked on a station page. The kernel gives up on that quiet moment after 2 minutes. Even then it does not switch in the middle of a print.

Switching consists of two actions. First the kernel records `current` and `previous` in its database, and Support shows `switched <new> from <old>`. Second, the router is pointed at the new version. Any request already under way completes on the old version.

## 7. Open pages reload

Each station page calls `/kernel/version` every 2 seconds. If the answer is not the version the page was rendered by, the page reloads. It holds off while a request is in flight and for 5 seconds after the operator's last input. After the reload, the Print page restores the product, label and lot that were chosen.

An old page may ask for a path that the new version lacks. That request ends up on the new version's start page instead of an error page.

## 8. Probation

The previous version remains loaded for 5 minutes after the switch, without receiving requests. Any of the following rolls the new version back:

- Its pages produce 5 unhandled errors inside 60 seconds.
- Two prints fail.
- `selfCheck()` fails or needs more than 10 seconds. The kernel calls it every 30 seconds.

A rollback points the router at the previous version again. Support shows `rolled_back` and the reason, the failed version joins the bad list, and open pages reload the way step 7 describes. At worst the operator loses the one action that failed.

Rolling back does not undo migrations. For that reason a release only ever adds tables and columns, and a table is dropped in the release after the one that removed the code using it.

If another release arrives while probation is running, it is staged and waits until probation is over.

## 9. Retire

After probation passes, the kernel stops the previous version as soon as its requests have finished, waiting 30 seconds at most. It then releases the classloader and deletes the folder. Support shows `retired <old> after probation of <new>`, and `state\modules` is back to a single version.

## If the station restarts

`current` and `previous` are kept in the kernel database.

- At start the kernel loads `current` from `state\modules` and runs its self-check again.
- A recorded `previous` means the restart fell inside probation. The kernel loads that version as well and begins probation again.
- When `current` fails to start, the kernel moves to `previous` and records the reason.
- When both fail, the station shows the waiting page with the reason. It takes the next release the server publishes.

The server is not needed for a restart. The station returns on the version it already holds.

## What the server sees

The station reports after every poll: its module version, its UP and how the last sync went. Releases and Workstations display these. A failed download or signature check appears there as the last result. A self-check rejection or a rollback is shown only on the station's Support page. On the server it looks like a station that has stayed on the old version.

## Going back to an older version

Publishing an old release a second time has no effect, because stations skip a lower release sequence. The **Roll back to** button on the Releases page publishes the old build again under a new and higher sequence, for example `v4-r8`. Stations then take it through the same nine steps.

A station refuses a version on its bad list by name. Once the problem is fixed, publish the release under a different name.

## Where to look

| What | Where |
|---|---|
| Every step and its result | Station Support page, **Update history** |
| The reason for a rejection | The `rejected` row there, and `state\kernel.log` |
| Which version each station runs | Server, Workstations and Releases pages |
| The downloaded zip | `C:\StationKernel\state\downloads\` |
| The unpacked versions | `C:\StationKernel\state\modules\` |
| Common rejection reasons and fixes | [Developer guide](DEVELOPER.md#when-a-release-is-rejected) |

## Data is separate

A release does not contain products, labels or any other synced table. Those arrive in the same poll as a signed snapshot. The kernel checks its hash and signature in the same way and then swaps the station's copy for it in one transaction. Changing data therefore involves no release, no switch and no probation.

## In dev mode

With `--dev`, the kernel reads the module from the build folder and ignores the server's releases. Steps 4 and 5 are unchanged, so a broken migration or self-check is caught on the developer's own machine. Dev mode has no signature check and no probation, and it does not wait for a quiet moment.

## Code

| Step | Class in `station-kernel` |
|---|---|
| Poll, download, verify | `sync/SyncClient`, `sync/Verifier`, `sync/ModuleManifest` |
| Unpack, load, scan | `module/ModuleUpdater`, `module/Generation`, `module/BytecodeScanner` |
| Migrate, self-check | `module/MigrationRunner`, `module/ModuleUpdater.check` |
| Switch, probation, rollback, retire | `module/ModuleUpdater`, `module/Probation` |
| Page reload | `resources/station-kernel/static/live-update.js` |
