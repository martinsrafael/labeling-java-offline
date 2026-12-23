# Setting up the station kernel on a Windows station

This walks you through installing the Java station kernel on a labeling station's Windows PC so it starts automatically with Windows and keeps running in the background. No one has to log in and start it by hand. The operator only sees the station pages in Edge.

Along the way you'll put the kernel in a folder that only the computer's admin account and the service itself can open. The kernel has no `.env` file: the server URL, station id, scale and printer settings are typed on its Setup page and kept in `state\kernel.db`. The lockdown stops a regular Windows user on the same PC from replacing `station-kernel.jar` or editing that database.

Do the steps in order. Later steps assume earlier ones are done.

None of these steps has been run on a real station yet. They were checked against the code and the WinSW and Edge documentation, so note anything that behaves differently on the first install.

## What you'll need

- The station PC (Windows 10 or 11, 64-bit), with admin rights
- Edge or Chrome on that PC. Some locked-down Windows builds ship without the new Edge, so check first
- Internet access on that machine, for the downloads in steps 3 and 6
- `station-dist.zip`, built with `scripts/package-dist.sh` (it holds `StationKernel\station-kernel.jar` and an empty `jre` folder)
- The server URL, such as `http://192.168.0.10:4000`, and a station id (a number from 1 to 999, different on every station)

The station PC policy blocks `.bat` and `.ps1` files, so every command below is typed into PowerShell, not saved as a script.

If the Node station-host is installed on this PC, remove it first (the last section of its guide). Both listen on port 4002, and the Java kernel's port can't be changed.

## Step 1 - Create the folder and lock it down

Everything lives in `C:\BoarsHead\StationKernel`. Open PowerShell **as Administrator** and run:

```powershell
mkdir C:\BoarsHead\StationKernel
icacls C:\BoarsHead /inheritance:r /grant:r "SYSTEM:(OI)(CI)F" "BUILTIN\Administrators:(OI)(CI)F"
icacls C:\BoarsHead\StationKernel /inheritance:r
icacls C:\BoarsHead\StationKernel /grant:r "SYSTEM:(OI)(CI)F"
icacls C:\BoarsHead\StationKernel /grant:r "BUILTIN\Administrators:(OI)(CI)F"
```

The first `icacls` locks the parent folder. Without it, Windows lets any user rename `C:\BoarsHead` while the service is stopped and put another folder in its place, and the service would then run their files as `SYSTEM`. If `C:\BoarsHead` already holds something regular users need, they lose access to it, so move that elsewhere first.

If `C:\BoarsHead` already exists, empty it, delete it and let the first command create it again. These commands do not remove permissions that were given directly to a user, or change who owns the folder.

The other three do the same for `StationKernel`: turn off permission inheritance, then give full control only to `SYSTEM` (the account the service will run as) and `Administrators`. Everyone else, including regular user accounts on this PC, loses access.

Check it worked:

```powershell
icacls C:\BoarsHead
icacls C:\BoarsHead\StationKernel
```

You should see only `NT AUTHORITY\SYSTEM` and `BUILTIN\Administrators` listed for each.

To do it by clicking instead, for each of the two folders: right-click the folder → Properties → Security tab → Advanced → "Disable inheritance" → "Remove all inherited permissions", then add `SYSTEM` and `Administrators` back with Full Control.

## Step 2 - Deploy the kernel

From here on, put files into `C:\BoarsHead\StationKernel` from the PowerShell window running as Administrator, not with File Explorer. Explorer runs without admin rights, so it asks for permission to open the folder, and clicking **Continue** adds your own account to the folder's permissions, which undoes step 1.

Extract `station-dist.zip` into `C:\BoarsHead` (change the path if the zip isn't in your Downloads folder):

```powershell
Expand-Archive -Path C:\Users\<you>\Downloads\station-dist.zip -DestinationPath C:\BoarsHead
```

The zip's top folder is `StationKernel`, so the jar ends up at `C:\BoarsHead\StationKernel\station-kernel.jar`, next to an empty `jre` folder.

The kernel has no other dependencies. It reads its database through the SQLite that ships with Windows (`System32\winsqlite3.dll`), so no DLL is unpacked or installed.

## Step 3 - Add Java 25

The kernel needs Java 25 and brings its own copy, so nothing is installed system-wide.

1. Go to <https://adoptium.net/temurin/releases/> and pick Operating System **Windows**, Architecture **x64**, Package Type **JRE**, Version **25**. Download the **.zip** (not the .msi). Check it before you unpack it: run `Get-FileHash` on the zip and compare the result with the SHA-256 checksum on the download page.
2. The zip has one folder, named like `jdk-25.0.5.1+2-jre`. Its **contents** go into `C:\BoarsHead\StationKernel\jre`, so that `java.exe` ends up at `C:\BoarsHead\StationKernel\jre\bin\java.exe` (not one folder deeper). In the Administrator PowerShell, using the name of the zip you downloaded:

   ```powershell
   Expand-Archive -Path C:\Users\<you>\Downloads\<the JRE zip>.zip -DestinationPath $env:TEMP\jre25
   Copy-Item "$env:TEMP\jre25\jdk-25*-jre\*" C:\BoarsHead\StationKernel\jre -Recurse
   Remove-Item $env:TEMP\jre25 -Recurse
   ```

Confirm it's there:

```powershell
C:\BoarsHead\StationKernel\jre\bin\java.exe -version
```

It should print `openjdk version "25..."`.

## Step 4 - Run it by hand and fill in Setup

Before wrapping this in a service, make sure it runs, and enter this station's settings. In PowerShell as Administrator:

```powershell
cd C:\BoarsHead\StationKernel
.\jre\bin\java.exe --enable-native-access=ALL-UNNAMED "-Dstation.home=C:\BoarsHead\StationKernel" -jar station-kernel.jar
```

Keep the quotes. Without them PowerShell splits the `-D` argument at the dot, and Java doesn't start.

You should see `station kernel listening on http://127.0.0.1:4002`, and Edge opens on the Setup page. If it doesn't, open <http://127.0.0.1:4002/setup> yourself.

On the Setup page, fill in:

| Field | What to put there |
| --- | --- |
| Server URL | The URL of the server this station syncs from |
| Station id | This station's number, 1 to 999 |
| UP | Press **Test connection**, then pick the plant |
| Sync | Leave automatic sync on. It runs every 10 seconds unless you change it |
| Scale | The scale's COM port, baud, framing, line delimiter and read timeout |
| Printer | Serial (COM port, baud, framing and flow control) or Network (IP address), resolution (203 or 300 dpi), text font, and Move right/down |

Press **Save**. The scale and printer settings are explained in [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md). Before you stop, it's worth printing the ruler from the Support page and one label from the Print page. The Print page appears once the first sync has brought a module.

Setup has no password in this version, so anyone at the station can open it and change these settings. A local admin password that IT creates while configuring the station is planned. It is a password of the station program, not a Windows account. It will cover Setup and changing the tare or the establishment. Support and the other pages stay open.

Open a second PowerShell window and check that the kernel answers:

```powershell
curl.exe http://127.0.0.1:4002/kernel/version
```

You should get JSON back, such as `{"module":"v7","csrf":"..."}`. `"module":null` means no module has been downloaded from the server yet.

Go back to the first window and press Ctrl+C to stop it. WinSW will start it from now on. The settings you saved stay in `C:\BoarsHead\StationKernel\state\kernel.db`.

## Step 5 - The sync secret

On sync, the kernel sends the station id as `X-Client-Id` and a client secret as `X-Client-Secret`. In this version the secret is fixed in the code (`SyncClient.CLIENT_SECRET`), so it's the same on every station and can't be set per station. That's fine for testing, not for a real station. Each station will have its own client id and secret, typed on Setup and changed there when they expire. That is not built; until then there's nothing to enter here.

## Step 6 - Install WinSW and register the Windows Service

WinSW turns the `java` command into a Windows Service that starts on boot and restarts itself if it crashes. The kernel hasn't been run under WinSW on a real station yet, and we don't know if the station PC policy lets this exe run, so check step 8 carefully the first time.

Open WinSW's latest release on GitHub (<https://github.com/winsw/winsw/releases/latest>) and download `WinSW-x64.exe` (64-bit, self-contained, no separate .NET install needed). This guide was checked against version 2.15.0. Don't take a 3.0 pre-release from the full list. Since version 2.12.0 the exe doesn't unpack any files when it runs, so the policy on unpacked DLLs doesn't affect it.

This exe will run as `SYSTEM`, so make sure it is the right file. IT should approve one copy, write down its SHA-256 (`Get-FileHash`), and use that same copy on every station. Do the same for `station-dist.zip`.

`WinSW-x64.exe` 2.15.0 carries .NET 8 inside, which Microsoft stopped supporting in November 2026. If that's a problem, use `WinSW.NET462.exe` from the same release. It runs on the .NET Framework that comes with Windows (4.6.2 or later) and takes the same XML.

Create a folder for it and rename the download to match the service name:

```powershell
mkdir C:\BoarsHead\StationKernel\service -Force
Copy-Item C:\Users\<you>\Downloads\WinSW-x64.exe C:\BoarsHead\StationKernel\service\StationKernel.exe
Unblock-File C:\BoarsHead\StationKernel\service\StationKernel.exe
```

`Unblock-File` removes the "downloaded from the internet" mark, so Windows doesn't stop the exe from running. It also removes Windows' own warning, so run it only after the hash matches.

In the same folder, create `StationKernel.xml` (same base name as the exe, so WinSW picks it up). Open it in Notepad from the Administrator PowerShell, so the save isn't blocked by step 1:

```powershell
notepad C:\BoarsHead\StationKernel\service\StationKernel.xml
```

Answer **Yes** to create the file, and paste in:

```xml
<service>
  <id>StationKernel</id>
  <name>StationKernel</name>
  <description>Labeling station kernel (Java)</description>
  <executable>C:\BoarsHead\StationKernel\jre\bin\java.exe</executable>
  <arguments>--enable-native-access=ALL-UNNAMED -Dstation.home=C:\BoarsHead\StationKernel -jar C:\BoarsHead\StationKernel\station-kernel.jar --no-browser</arguments>
  <workingdirectory>C:\BoarsHead\StationKernel</workingdirectory>
  <logpath>C:\BoarsHead\StationKernel\logs</logpath>
  <log mode="roll-by-size">
    <sizeThreshold>10240</sizeThreshold>
    <keepFiles>8</keepFiles>
  </log>
  <onfailure action="restart" delay="10 sec"/>
</service>
```

What the arguments do:

- `--enable-native-access=ALL-UNNAMED` lets the kernel call Windows directly for the COM ports and SQLite. The jar's manifest asks for the same, so the kernel also runs without the flag.
- `-Dstation.home=...` is the folder the kernel keeps `state\` in. It must come before `-jar`, and it must be the same folder as in step 4, or the service starts with an empty Setup.
- `--no-browser` stops the kernel from opening Edge. A service has no desktop to open it on; step 7 opens Edge for the operator instead.

Install and start it:

```powershell
mkdir C:\BoarsHead\StationKernel\logs -Force
cd C:\BoarsHead\StationKernel\service
.\StationKernel.exe install
.\StationKernel.exe start
```

With no `<serviceaccount>` element in the XML, WinSW installs the service to run as `LocalSystem`, which is the account step 1's folder permissions were set up for. There is no password to manage. Production will use a service account with rights only to the station folder and the devices instead; the steps for it are not written yet (see [PRODUCTION-SECURITY.md](PRODUCTION-SECURITY.md#station-pc)). The service starts with Windows, because WinSW's default start mode is `Automatic`. If the kernel stops on its own, Windows starts it again after 10 seconds.

The kernel also has its own **Start automatically after Windows login** option on the Setup page, which adds a registry entry for the logged-in user. Don't use it alongside the service: it's hidden unless the kernel is started with `-Dstation.autostart=true`, it only starts the kernel after that user logs in, and it hasn't been tried on a real station.

## Step 7 - Open the station pages when the operator logs in

The service serves the pages on `http://127.0.0.1:4002`, and Edge shows them. Put an Edge shortcut in the Startup folder that every user shares:

1. Open your Downloads folder in File Explorer. The Startup folder is protected, so make the shortcut here and copy it in step 5.
2. Right-click → New → Shortcut.
3. For the location, enter:

   ```
   "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe" --kiosk http://127.0.0.1:4002 --edge-kiosk-type=fullscreen --no-first-run
   ```

   Check that `msedge.exe` is in that folder on this PC, and change the path if it isn't.

4. Name it `Station`, and finish.
5. In the Administrator PowerShell, copy it to the Startup folder:

   ```powershell
   Copy-Item C:\Users\<you>\Downloads\Station.lnk "C:\ProgramData\Microsoft\Windows\Start Menu\Programs\StartUp"
   ```

`--kiosk` with `--edge-kiosk-type=fullscreen` opens the pages full screen with no address bar, for the 1280×1024 touchscreen. It is an InPrivate window with no idle timeout. To reach Setup from it, use the **Support** link at the bottom of the page, then **Setup** at the top. Alt+F4 closes Edge, and it doesn't come back until the next login or until you open the shortcut. Leave out those two flags if you want a normal Edge window while testing. Use Edge or Chrome; the pages don't work in Internet Explorer.

The pages answer only on this PC. The kernel listens on `127.0.0.1`, so they can't be reached from the network.

## Step 8 - Confirm everything works

```powershell
Get-Service StationKernel
```

`Get-Service` should show `Running`. Check that it's serving:

```powershell
curl.exe http://127.0.0.1:4002/kernel/version
```

Then:

- Restart the PC and log in as the operator's Windows user. Edge should open on the Print page, with the settings from step 4. "Waiting for first sync" means no module has arrived from the server yet.
- On the Support page, check **Module version**, **Last sync** and the printer status. The scale reading is on the Print page.
- Print a label, to confirm the service can reach the scale and the printer.
- Confirm the lockdown from step 1: as a regular (non-admin) user, opening `C:\BoarsHead\StationKernel` should be denied, while the pages keep working in Edge.

You're done. The station will now start the kernel automatically every time this PC boots.

## If something goes wrong

The service's logs are in `C:\BoarsHead\StationKernel\logs`: `StationKernel.wrapper.log` for WinSW itself, and `StationKernel.out.log` and `StationKernel.err.log` for what the kernel prints. The two kernel files roll over at 10 MB, and WinSW keeps 8 old ones. The kernel's own log is `C:\BoarsHead\StationKernel\state\kernel.log`, and its last 200 lines are also on the Support page.

| Symptom | Likely cause | Fix |
| --- | --- | --- |
| Service won't start / stops immediately | Wrong path to `java.exe` or `station-kernel.jar` in `StationKernel.xml` | Re-check the `<executable>` and `<arguments>` lines; run `C:\BoarsHead\StationKernel\jre\bin\java.exe -version` |
| `UnsupportedClassVersionError` in the logs | The `jre` folder holds an older Java | Replace it with the Java 25 JRE from step 3 |
| Step 4 fails with `Could not find or load main class .home=...` | The `-Dstation.home` argument was typed in PowerShell without quotes | Put quotes around the whole argument, as in step 4 |
| `SQLite library not found` | This Windows has no `System32\winsqlite3.dll` | The kernel can't run on this PC without it; report the Windows version |
| Logs show "access denied", or Setup changes aren't kept | SYSTEM doesn't have access to the folder | Re-run step 1's `icacls` commands, then check with `icacls C:\BoarsHead\StationKernel` |
| Setup is empty under the service but was filled in by hand | `-Dstation.home` in the XML points to another folder | Make it `C:\BoarsHead\StationKernel`, as in step 4 |
| curl gets connection refused | The service isn't running | `Get-Service StationKernel`, then read the logs |
| `cannot bind 127.0.0.1:4002` or "Address already in use" in the logs, and the service keeps restarting | Something else is on port 4002: the Node station-host, or a kernel you started by hand | Stop the other program; the Java kernel's port is fixed at 4002 |
| Edge shows "can't reach this page" after login | Edge opened before the service was up | Wait a few seconds and press F5 |
| Scale shows `no data`, or labels print wrong | Scale or printer settings | See [SCALE.md](SCALE.md) and [PRINTER.md](PRINTER.md) |

## Replacing a station PC

Pallet numbers are made from the station id and a counter in `state\kernel.db`. On a new PC the counter starts again from the beginning. If the new PC keeps the old station id, it repeats pallet numbers already used. The server keeps the first record for each number and drops the new one without an error.

A replacement PC always gets a station id that was never used before. Do not use the old id again, and do not copy the old `state` folder.

- **The old PC still works:** check on its Support page that **Waiting to upload** is 0, then stop its service and install the new PC.
- **The old PC is lost or its disk failed:** install the new PC. Records the old PC had not uploaded are lost.

The same applies if `state\` is deleted on a PC that has already printed.

## Updating or removing it later

New module versions (the station pages and label printing) arrive from the server on their own. Only the kernel itself, `station-kernel.jar`, is updated by hand.

**To update:** stop the service, replace `station-kernel.jar` (leave `state\`, `jre\`, `service\` and `logs\` alone), then start it back up.

```powershell
C:\BoarsHead\StationKernel\service\StationKernel.exe stopwait
```

`stopwait` returns once the service has stopped. Plain `stop` returns straight away, and Windows won't replace the jar while Java still has it open.

Copy the new `station-kernel.jar` from `station-dist.zip` over the old one, and start the service again:

```powershell
Expand-Archive -Path C:\Users\<you>\Downloads\station-dist.zip -DestinationPath $env:TEMP\kernel-update
Copy-Item $env:TEMP\kernel-update\StationKernel\station-kernel.jar C:\BoarsHead\StationKernel -Force
Remove-Item $env:TEMP\kernel-update -Recurse
C:\BoarsHead\StationKernel\service\StationKernel.exe start
```

To update Java, stop the service the same way, empty the folder with `Remove-Item C:\BoarsHead\StationKernel\jre\* -Recurse`, fill it again as in step 3, and start the service.

**To remove it entirely:** first check on the Support page that **Waiting to upload** is 0. Then:

```powershell
C:\BoarsHead\StationKernel\service\StationKernel.exe stopwait
C:\BoarsHead\StationKernel\service\StationKernel.exe uninstall
Remove-Item "C:\ProgramData\Microsoft\Windows\Start Menu\Programs\StartUp\Station.lnk"
```

The files stay in `C:\BoarsHead\StationKernel`. Deleting that folder also deletes the station's settings and database, including any records still waiting to upload to the server.
