# Production security

What has to be settled before stations and the server run in production. The current version leaves these topics out on purpose. [ARCHITECTURE.md](ARCHITECTURE.md#6-security) describes the protection that exists today and the known gaps.

Each topic is marked **decided** or **proposed** (a recommendation nobody has approved yet). Points that still need an answer are listed under "To settle". Unless the text says something works today, it is not built.

## Signing keys

**Decided:** one key pair per environment. The kernel is updated by hand only.

**Decided:** the private key is kept in a secret store with an offline backup, and every kernel also carries a standby public key.

The public keys are inside the kernel jar. With the standby key in place, the server can change keys with no station visit. A stolen key stays trusted on each station until its kernel is replaced. The current kernel has one key only, so losing that key stops data and releases until every kernel is replaced.

| Step | How |
|---|---|
| Create | **Proposed:** one named person per environment creates the pair. Never reuse the development key, which is in git |
| Store | In a secret store that only the server's own account can read |
| Back up | One offline copy, kept apart from the server's backups |
| Replace | Change the server to the standby key, then visit the stations with a kernel that has a new standby and no longer trusts the old key. See [RELEASE.md](RELEASE.md#one-signing-key-per-environment-not-built) |
| Prepare for theft or loss | Keep the standby private key offline, apart from the main one |

## Station sign-in to the server

**Decided:** Entra ID, separate from staff sign-in. Each station has its own client id and client secret, so a stolen PC can be cut off without touching the others.

**Decided:** the server ties the station id to that credential, so a station can act only under its own id.

The client secret is the password the station program uses to sign in to the server. IT creates it in Entra ID and types it on that station's Setup page. Operators never see or use it.

**Decided:** the client id and client secret can be changed on the Setup page at any time, behind the admin password. Changing them needs no new kernel, reinstall or restart.

**Proposed:** Setup never shows the saved secret; typing a new one replaces it, as in the mockup. **Test connection** tries the new values before they are saved, so a typing mistake does not stop the sync.

Entra client secrets expire. An expired one stops that station's sync while labels keep printing, so nobody at the station may notice. **Decided:** IT renews the secrets, by typing the new one on Setup before the old one ends. **Proposed:** the labeling portal shows each secret's end date.

## Setup password and reset code

**Decided:** IT creates a local admin password when configuring the station. The admin is an administrator of the station program, not of Windows. Leadership knows the operators and decides who the admin is. The password covers Setup and changing the tare or the establishment. Operators have no login.

**Decided:** a forgotten password is reset with the MFA between the station kernel and the labeling portal, as in the mockup:

1. The station shows a station code. The admin calls IT and reads it out.
2. IT signs in to the labeling portal, opens that station and types the station code.
3. The portal gives a reset code. IT reads it back, and the admin types it. It works once, on that station only, for 15 minutes. Five wrong codes lock the reset for 15 minutes.
4. The admin chooses a new password. IT does not have to be at the station.

Whoever types the reset code gets the admin password, so IT gives a code only to the admin leadership named for that station. **Decided:** IT confirms that the caller is that admin, and the portal records each code it gives.

The station works out the expected code from a key it shares with the portal, so the reset works while the station is offline. **Proposed:** the two agree on that key when the station is paired with the server during Setup, and pairing again replaces it.

To settle when this is designed:

- where IT finds the current list of admins;
- a limit on wrong passwords. The mockup limits wrong reset codes only;
- how long the station stays unlocked after the password is typed.

**Decided:** the password is stored only as a slow, salted hash, and the client secret is stored encrypted. The hash, the reset key and the client secret never show on Support's Database page, because Support stays open.

**Proposed:** wrong-try counts and used codes must survive a restart.

Because Support stays open, anyone at the station can send ZPL from it. ZPL can also change the printer's own settings, so a printer that behaves oddly may have been reconfigured there.

## HTTPS

**Decided:** HTTPS between station and server, and for the labeling portal. IT issues and renews the certificates.

The kernel runs on its own Java, which by default uses the certificate list inside the `jre` folder and not the Windows one. A certificate from a company authority that Windows trusts would be refused. The setup guide will need a step that makes Java trust it, and that step has to be repeated when `jre` is replaced.

## Station PC

**Decided:** operators use a basic Windows account. The folder lock in the setup guide depends on that: a Windows administrator can open the folder.

**Decided:** the automation team tests and validates the application, BitLocker included, on the first station before a release goes to all of them. Nothing in `state\` is encrypted today, so without BitLocker anyone with a stolen disk can read it.

**Decided:** the disk is encrypted with BitLocker, the PC runs only approved programs, and each network printer accepts port 9100 only from the stations that use it. The kernel runs under a service account with rights only to the station folder and the devices. It checks release signatures again at every start and has no `--dev` mode. IT keeps the update schedule for Windows, Java and the kernel.

The setup guide still installs the kernel as `LocalSystem`. The service account and its folder permissions have to be added there and tried on a station.

**Proposed** in addition, set by IT:

- Firmware has a password, and the PC starts only from its own disk.
- Windows assigned access keeps the operator in the browser. Kiosk mode alone does not: Alt+F4 closes Edge and shows the desktop.

[OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md) has the install steps, the download checks and how to replace a PC.

## Server

**Decided:** it runs on the Kubernetes cluster already in use.

The current server was written for one PC, and these parts have to change or be configured:

| Part | Today | On Kubernetes |
|---|---|---|
| Database | An H2 file next to the jar | Oracle, as decided. With H2, the file needs a persistent volume |
| `releases/` | A folder next to the jar | **Decided:** a secure folder that only the server can access. It is on a persistent volume, because a restarted pod loses its own files. `app.releases` sets the path, so no code change is needed |
| Number of copies | Built for one: publishing is locked inside one process, and station status is kept in memory | **Decided:** one instance. Station status moves to the database, so a restart does not lose it |
| Signing key | A file in `keys/` | A Kubernetes Secret mounted as a file. `app.signing.private-key` already accepts another path. Limit who can read Secrets in that namespace |
| HTTPS and staff sign-in | None | HTTPS at the ingress. `/sync/**` stays outside the Microsoft sign-in |
| Upload size | No limit | The ingress limit must allow a release zip. Stations refuse one over 50 MB |

There is no `Dockerfile` or manifest in this repository yet.

**Decided:** the database and the releases are backed up, and the signing key is backed up separately. The service is reachable from stations and staff only. Forms are protected against requests forged by other websites, and uploads and records have size limits.

**Proposed:** try a restore before go-live.

A record that a station has not uploaded yet exists only on that PC. If its disk fails, the record is lost. The automation team watches for stations that stopped syncing; see [Records and alerts](#records-and-alerts).

## Who can publish

**Decided:**

- Staff sign in with Microsoft SSO, and a person publishes by hand.
- A release goes to one station first. The automation team checks it there, including security and threads that block each other. Then it is enabled for every station. [RELEASE.md](RELEASE.md#3-publish-to-a-test-server-first) has the checks and what the server still needs for this.

**Decided:** two separate roles, one to publish to the first station and one to enable the release for all. The automation team holds the second.

Each server signs any zip uploaded to it, so the signature does not prove that production got the zip that was tested. **Proposed:** record the zip's SHA-256 in the test environment and compare it before publishing to production. [RELEASE.md](RELEASE.md#4-publish-to-the-real-server) has the commands. Build releases on a controlled build machine that also checks the libraries for known vulnerabilities; there is none today.

## Source repository

**Decided:** production code goes to a new repository.

Copy the source files without the git history, and leave out `server/keys/`, `dist/` and the `server-data` database files. The development private key is in this repository's history and inside `dist/server-dist.zip`. Add a `.gitignore` before the first commit. The kernel gets the new environment's public key.

## Records and alerts

Today a rejected release, a rollback and a Setup change can be seen only at the station, if at all.

**Decided:** the automation team monitors the stations in the labeling portal.

The portal already shows, for each station, when it was last seen, its module version, its last sync result and how many records wait to upload. Three things are missing for monitoring:

- The list is kept in memory. After a server restart, a station that is off or offline is not in it at all, so the station with the problem is the one nobody sees. The list has to be stored, and show every station that should be there.
- Nothing marks a station that has been silent too long. Someone has to read the times.
- A rejected release still shows `ok`.

**Decided:** the server keeps who published, rolled back or edited data, and when. The portal alerts the automation team when a station stops syncing. A replaced PC gets a new station id, and the server reports an error when two different records have the same number.

**Proposed:** stations also report rejections, rollbacks and Setup changes, and a rejected release raises an alert.

## When something goes wrong

**Proposed** first steps. Those marked * need parts that are not built.

| Event | First steps |
|---|---|
| Station PC lost or stolen | Disable its credential*. Replace the PC under a new station id. Check the server for records under the old id after the date it went missing |
| Station credential leaked | Replace it in Entra ID and on that station's Setup* |
| Signing key leaked | Take the server off the network. Change to the standby key*. Replace the kernel on every station so the old key is no longer trusted. Compare each station's module version with the published one |
| Bad release | [Roll back](RELEASE.md#roll-back) or publish a fixed build. Then check on the server which stations took it |
| Server lost | Stations keep printing. Restore the database, the releases and the key, then check that stations come back in the **Stations** table |
