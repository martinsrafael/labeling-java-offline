# Release guide

How to get a change from your machine to the stations, check that it arrived, and take it back. [UPDATE-FLOW.md](UPDATE-FLOW.md) describes what the station does with a release after you publish it.

## Which kind of change is it

| You changed | How it ships | Who has to do something |
|---|---|---|
| Products, labels or other synced data | Save it on the server's admin pages. Stations take it on the next sync | Nobody |
| `station-module`: pages, Java code, migrations | [Publish a release](#ship-a-station-module) | Whoever publishes |
| `station-module-api` | [A new kernel](#ship-a-kernel) on every station, then a module release that uses the change | IT, at each station |
| `station-kernel` | [A new kernel](#ship-a-kernel) on every station | IT, at each station |
| `server` | [Replace the server jar](#ship-a-server) | Whoever runs the server |

A change that touches more than one of these ships in this order: server, then kernels, then the module release. Removing a synced table is the exception. The module that stops reading it goes first, see [Remove a synced table safely](DEVELOPER.md#remove-a-synced-table-safely).

Synced data has no rollback. To undo a change, edit the record back. Support shows the station's **Data version** and **Last sync**.

## Compatibility rules

Stations update at different times, and a station that was switched off can skip releases. A server, a kernel and a module of different ages have to work together.

- **Migrations only add.** Rollback does not undo them, so the previous version must run on the new tables. Drop a table one release after the code that used it is gone.
- **A release carries every migration its code needs,** including those shipped in earlier releases. A station runs only the files in the zip it receives, and files it already ran are skipped. `<migrations.include>` takes one file name or pattern; `V*.sql` includes them all.
- **Never edit a migration that has shipped.** A changed file under the same name rejects the release. Add a new file.
- **A new module API method needs a default body, and the module needs a guard.** The default body lets modules built before the change keep working on the new kernel. On an older kernel the call throws `NoSuchMethodError`. Catch it as `StationPrinter` does, until every station has the new kernel.
- **Do not change or remove an API method.** Modules already published were compiled against it.
- **`apiVersion` stays `1`.** The kernel accepts only the exact value it was built with, so a module with another value is rejected by every kernel in use today.
- **When the snapshot format changes, deploy the server before the kernels, and keep the new format readable by the old kernels.** A kernel that cannot read the snapshot fails the whole poll, so that station gets no releases either. For example, today's kernel stops with `snapshot lacks tables` against a server that does not send the `tables` list.
- **New fields in the synced JSON are safe.** The module ignores fields it does not know. A change to the label JSON has to be made in both `server` and `station-module`, because each has its own copy of the label classes.

## Ship a station module

### 1. Build and test

1. Add a release profile, for example `v8`. See [Create a new release profile](DEVELOPER.md#create-a-new-release-profile), and check the migrations rule above.
2. Try it on the dev kernel. This runs the migrations, the self-check and the page test, but not probation.
3. Run the automated tests. See [TEST.md](TEST.md#automated-tests).
4. Build the zip:

   ```
   mvn -pl station-module -am package -DskipTests -Drelease=v8
   ```

   It is written to `station-module/target/releases/v8.zip`. On Windows see [Build on Windows](DEVELOPER.md#build-on-windows-powershell).

Write down the git commit with the release name. The zip does not record it.

### 2. Name and sequence

| | Rule |
|---|---|
| Name | 1 to 64 letters, digits, dots or dashes, starting with a letter or digit. A name that was published once cannot be uploaded again. Do not end it in `-r<number>`, which **Roll back to** uses |
| Sequence (`releaseSeq`) | A station takes a release only if its sequence is higher than the one it runs. An upload gets the highest sequence in the server's `releases` folder plus one, whatever the pom says |

Ship by upload. Do not copy zips into the `releases` folder of a running server: the pom's sequence may be too low by then, and replacing a published zip gives stations different code under the same name.

The next sequence is worked out from the zips in that folder. When you clean it up, keep the published zip and the one with the highest sequence. Without the published zip, stations are offered nothing. Without the highest one, the server can hand out a sequence that stations ignore.

### 3. Publish to a test server first

In production a release will go to one station first. The automation team checks it there, and only then is it enabled for the others. Publishing stays a manual step.

The server cannot do that yet: publishing reaches every station that points at it. Until it can, use a separate server with one station. To build it, the server has to keep two releases, one for the chosen station and the current one for the rest, and pick by station when a station asks for updates. Stations already send their id with every request, so this changes the server only.

What to check on the first station:

- Print, reprint and close a pallet, and compare the printed labels with the expected ones.
- Leave it working through at least one full shift, and read `kernel.log` for errors.
- Look for threads waiting on each other. The station's self-check runs every 30 seconds for the first 5 minutes with a 10-second limit, so it finds only a lock that the self-check itself meets. A page that hangs is not counted as an error, so someone has to use every page while the scale and printer are busy.
- On a PC with BitLocker on, restart it and check that the station comes back and prints.
- Run the security checks. They are not written yet.

To publish to the test server:

```
mvn -pl station-module -am package -DskipTests -Drelease=v8 -Dpublish.server=http://TEST-HOST:4000 -Dpublish.name=v8
```

It prints `Published release v8 (sequence <n>) to ...`. If the server refuses it or cannot be reached, it prints `PUBLISH FAILED:` with the reason and the build fails. Without `-Dpublish.name` the name is `wip-v8-<date>-<time>`, which suits repeated tries.

### 4. Publish to the real server

On the Releases page, use **Upload a release** with the same `v8.zip` you tested, type the name and leave **Publish** ticked. You do not need to rebuild. The zip itself is not signed: each server signs what it serves with its own key.

First check that it is the same file. Write down its SHA-256 when you publish it to the test server, and compare it here:

```
shasum -a 256 station-module/target/releases/v8.zip
```

On Windows use `Get-FileHash`. A rebuild gives a different hash, so keep the zip you tested.

The admin pages have no login today, so anyone who can reach port 4000 can publish.

### 5. Check that it arrived

1. On the server's Releases page, the **Stations** table shows each station's **Module version**. With the default sync interval, expect the new name within about 15 seconds on an idle station, and a little over 2 minutes on a busy one. A station with a longer interval, or with automatic sync off, takes it at its next sync.
2. Wait 5 more minutes. Until probation ends, a station can still go back by itself.
3. Look at the table again. For a station still on the old version, check **Last seen** first, then open Support on that station and read **Update history**.

`ok` under **Last result** does not mean the release was accepted. A self-check rejection or an automatic rollback shows only on the station. The table is also empty after a server restart until stations poll again.

## Roll back

A release that fails probation rolls back without you. To take back one that passed, click **Roll back to** on the older release's row. The server publishes that build again under a new name and sequence, such as `v7-r12`, and stations treat it as an upgrade.

The older build goes through the self-check again, against today's tables:

| Going back | Result |
|---|---|
| To a release from before a table was added | Works. The table stays, unused |
| To a release whose table has since been dropped | Rejected: `no such table` |
| To a release with a `DROP TABLE` migration, on a station that never had the table | Rejected: `no such table` |

When a rollback is not safe, publish a fixed build under a new name. There is no way to unpublish: a station that has not taken the bad release yet will still take it until something newer is published.

## If a release is rejected

The station keeps its current version and the operator notices nothing. Read the reason in **Update history** on its Support page and look it up in [When a release is rejected](DEVELOPER.md#when-a-release-is-rejected). Then fix it and publish under a new name, because that station never tries the rejected name again.

If the reason is about the hash or signature, the station tries again on every poll. `signature invalid` on every station means the server's private key does not match the public key in the kernel jar.

## Ship a kernel

A kernel is updated by hand only, station by station. Sync never carries it. The pages are down while it is replaced, so pick a moment when the station is not in use.

1. Build it with `scripts/package-dist.sh`. The jar is in `dist/station-dist.zip`. The script also rebuilds every zip in `server/releases/`.
2. Try it on a test station with the module version that the other stations run now.
3. On each station, keep a copy of the old `station-kernel.jar`, then follow [Updating or removing it later](OFFLINE-CLIENT-SETUP.md#updating-or-removing-it-later). Leave `state\` alone: it holds the settings, the station's records and the uploads still waiting.
4. Open Support. Check **Module version** and **Last sync**, then print a test label.

**Kernel version** on Support is a constant in the code (`KernelApp.VERSION`, now `0.1.0`). It changes only when a developer edits it before building a kernel. Until that is part of each kernel release, it does not tell two builds apart. Compare the jar's hash instead, with `Get-FileHash` in PowerShell.

To go back, stop the service, put the old jar back and start it. This works only if the new kernel left the database readable for the old one, so a kernel change should only add to the kernel's tables. None of these steps have been tried on a Windows station yet.

## Ship a server

Production will run on Kubernetes; see [PRODUCTION-SECURITY.md](PRODUCTION-SECURITY.md#server). The steps below are for a server that runs from the jar on a PC.

Stations keep working while the server is down and sync again when it is back.

1. Build the jar with `mvn -pl server -am package -DskipTests`. It is written to `server/target/server-0.1.0-SNAPSHOT-exec.jar`.
2. Stop the server. Copy `server-data.mv.db`, `releases/` and the old `server.jar` to a safe place.
3. Replace only `server.jar`. Do not unzip `server-dist.zip` over a server in use: it overwrites `releases/` and `keys/`.
4. Start it in the same folder. Check that the Releases page shows the same **Published** release as before, and that stations come back in the **Stations** table.

To go back, put the old jar back and keep the current database. Restoring the database copy loses the records that stations have sent since, and stations do not send them again. The server has no migration tool: it creates tables that are missing and does not change existing ones, so a changed table needs its own code.

`scripts/package-dist.sh` copies the development private key into `dist/server-dist.zip`. Anyone with that zip can sign releases that today's kernels accept. Use it for development only.

## One signing key per environment (not built)

Decided on 2026-12-22. Today there is one key pair, it is in git, and every kernel jar trusts it. [ARCHITECTURE.md](ARCHITECTURE.md#one-signing-key-per-environment) lists what has to be built. For releases it will mean:

- The module zip stays the same for every environment. You upload it to each server, and each server signs it with its own key.
- The kernel jar differs per environment, because the public key is inside it. Each environment needs its own kernel build, and the files must be labelled so they are not mixed up.
- A station with the wrong kernel rejects both data and releases with `signature invalid`.
- Every kernel carries a standby public key as well. To replace a key, the server changes to the standby one, which the stations already trust. Each station then gets a new kernel by hand, which removes the old key and adds a new standby.
- `package-dist.sh` must stop copying the private key.

The labeling portal will also get Microsoft SSO (not built). The one-step publish from Maven has no browser to sign in with, so it will need its own token. Until that exists, publishing after SSO goes live means using the upload form.
