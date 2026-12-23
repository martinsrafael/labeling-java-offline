# Testing

There are two kinds of test: the automated tests, which run on a developer's machine with Maven, and a manual script on two Windows machines with the real scale and printer. Run the automated tests first. To try a page by hand without hardware, use the dev kernel and its [simulated hardware](DEVELOPER.md#use-the-simulated-hardware).

## Automated tests

Java 25 and Maven 3.9 are needed. Run every command from the project folder. No server or kernel has to be running: the end-to-end test starts its own on free ports.

| To run | Command |
|---|---|
| Everything | `scripts/build-releases.sh`, then `mvn clean verify` |
| All unit tests, without the end-to-end test | `mvn test` |
| One module and the modules it needs | `mvn -pl station-module -am test` |
| One class | `mvn -pl station-kernel -am test -Dtest=SetupPageTest -Dsurefire.failIfNoSpecifiedTests=false` |
| Only the end-to-end test | `mvn -pl station-kernel -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` |

Keep `-am`: without it Maven looks for the other modules in the local repository and fails if they were never installed. `failIfNoSpecifiedTests=false` is needed because the other modules have no test with that name. On Windows PowerShell, put quotes around each `-D` argument.

What each module's tests cover:

| Module | Covers |
|---|---|
| `station-module-api` | The `Response` helpers |
| `station-module` | The print page and pallet handling, which pages each release has, and the ZPL: sizes, fonts, directions, images and the DataMatrix |
| `server` | The catalog database, admin pages, publishing, upload and rollback of releases, and the signed sync endpoints |
| `station-kernel` | SQLite access, sync and signature checks, release staging, switch, probation, rollback and restart, the Setup and Support pages, and the serial and network hardware code |
| `station-kernel`, `EndToEndIT` | A real server and kernel together with a fake scale and printer. It publishes v1, v2-bad-check, v2-bad-runtime, v2, v3 and v4 in order, checks the rejection and the rollback, prints a box, and syncs a product change. A test clock skips the 5-minute probations. |

`EndToEndIT` and `BuiltReleasesStagingTest` load the zips in `server/releases/`, not the module Maven has just compiled. Run `scripts/build-releases.sh` after a change in `station-module` or `station-module-api`, or they test the old code. If the zips are missing, `EndToEndIT` fails and `BuiltReleasesStagingTest` is skipped.

Two tests in `WindowsSerialTest` run only on Windows, because they call the Windows serial API. A Mac or Linux build reports them as skipped. A third one runs everywhere except Windows.

No automated test covers releases v5 to v7 end to end, the JavaScript in the browser, or a real scale or printer. The two-machine test below covers those.

Reports are in `target/surefire-reports/` of each module, and `station-kernel/target/failsafe-reports/` for `EndToEndIT`.

## Two-machine Windows test

This script tests live updates on two Windows machines:

- Laptop: runs the server. It has no scale or printer.
- Station PC: Windows 10 IoT Enterprise, with the scale and the Zebra printer on COM ports, the same ones that worked with the earlier hardware test program (called "the bridge" below).

Section 14 and the optional step in section 5b also use the developer's Mac.

Company policy blocks `.bat` and `.ps1` files and DLLs unpacked at run time, so nothing here uses a script. The server starts from IntelliJ or from a typed `java` command, and the station from a typed `javaw` command.

Work through the sections in order. Each step says what to do and what should be seen. Write down anything that differs, and send back the Support page values from section 3.

Support's update history has the columns At, Version, Event and Detail. This script writes a row as `event version detail`, so `switched v2 from v1` means Event `switched`, Version `v2`, Detail `from v1`. The history lists the newest row first. This script lists rows in the order they happen, so on screen they appear bottom-up.

The Support page does not refresh by itself. Reload it (F5) before every "Support should show" check.

Allow about 2 hours. Most of it is waiting for 5-minute probations to end.

## What to copy to each machine

Run `scripts/package-dist.sh` on the Mac first. It builds everything and writes the two zips to `dist/`.

| Machine | Copy |
|---|---|
| Laptop | `dist/server-dist.zip`, `docs/usda/usda-meat.png` (section 12b-1) and the Eclipse Temurin 25 JRE for Windows x64 as a `.zip` (not the `.msi`) from adoptium.net. For section 15, or to run the server from IntelliJ, also the whole `poc-live-v2` folder and IntelliJ with a Java 25 JDK. |
| Station PC | `dist/station-dist.zip` and the same Temurin 25 JRE `.zip`. |
| Mac | Nothing to copy. It needs the `poc-live-v2` project, Maven, and the same network as the laptop (section 14, and the optional step in section 5b). |

`server-dist.zip` holds the folder `poc-live-v2-server` with `server.jar`, `releases\` (nine release zips, v1 to v7) and `keys\`. `station-dist.zip` holds the folder `StationKernel` with `station-kernel.jar` and an empty `jre\` folder.

## Before you start: keep both machines awake

Both machines must stay awake for the whole test. If either one sleeps, the station loses the server.

1. Plug both machines into power. Keep the laptop lid open.
2. In Settings > System > Power & battery > Screen and sleep (Windows 11), or Power Options (Windows 10), write down the current "plugged in" times for turning off the screen and for sleep.
3. On each machine, open a Command Prompt and run:

   ```
   powercfg /change standby-timeout-ac 0
   powercfg /change monitor-timeout-ac 0
   ```

   `0` means never.
4. After the test, restore your values in minutes, for example `powercfg /change standby-timeout-ac 30`.

Do not click inside a Command Prompt window that runs `java`. A click there selects text, and Windows then pauses the program until you press Enter. If a window's title starts with "Select", or the server or station seems frozen, click the window and press Enter.

## 1. Laptop: start the server

1. **Once per laptop**, open a Command Prompt with "Run as administrator" and run:

   ```
   netsh advfirewall firewall add rule name="poc-live-v2 4000" dir=in action=allow protocol=TCP localport=4000 remoteip=<station-ip>,<mac-ip>
   ```

   Put in the IP addresses of the station PC and the Mac, so other PCs cannot reach the server. The Mac needs it for section 14 and the optional step in section 5b; without a Mac, leave out the comma and `<mac-ip>`. It should answer `Ok.` If Windows later shows an "Allow access" dialog for Java, click **Allow**. That adds a rule for Java that lets other PCs in too, so remove it as well when you have finished. **Cancel** creates a rule that blocks the station.
2. Start the server one of two ways.

   **A. From IntelliJ.** Open `poc-live-v2\pom.xml` as a project and add the server run configuration from the README: module `server`, main class `com.boarshead.live.server.ServerApplication`, working directory the project's `server` folder. Run it.

   **B. From a Command Prompt.**
   1. Unzip `server-dist.zip`. You get a folder `poc-live-v2-server`.
   2. Unzip the Temurin JRE zip. It contains one folder, such as `jdk-25.0.1+8-jre`. Move it into `poc-live-v2-server` and rename it `jre`, so that `poc-live-v2-server\jre\bin\java.exe` exists.
   3. Open a Command Prompt in `poc-live-v2-server`: in Explorer, open the folder, type `cmd` in the address bar and press Enter.
   4. Type:

      ```
      jre\bin\java.exe -jar server.jar
      ```

      If Java 25 is already on the PATH, `java -jar server.jar` works too. The command must run inside `poc-live-v2-server`, because the server finds `releases\`, `keys\` and its database there.
   5. Leave the window open. Closing it stops the server.

3. The server prints Spring Boot start-up lines, including `Releases folder ... holds 9 release(s)`.
4. Run `ipconfig` in a Command Prompt and note the IPv4 address on the same network as the station PC, for example `192.168.1.20`. The server URL is then `http://192.168.1.20:4000`.
5. On the laptop, open `http://localhost:4000/admin/releases`. Nine releases are listed: v1, v2-bad-check, v2-bad-runtime, v2, v3, v4, v5, v6 and v7. "Published" says `none`, and "No stations have reported." is shown.

If the table instead says "No releases found in ...", the server was started in the wrong folder. Stop it and start it again from the folder named in step 2.

## 2. Station PC: start the kernel without scripts

1. Unzip `station-dist.zip` to `C:\`. You get `C:\StationKernel\station-kernel.jar` and an empty `C:\StationKernel\jre`.
2. Unzip the Temurin JRE zip. Delete the empty `C:\StationKernel\jre`, move the unpacked JRE folder (such as `jdk-25.0.1+8-jre`) into `C:\StationKernel`, and rename it `jre`. Check that `C:\StationKernel\jre\bin\javaw.exe` exists.
3. Press Windows+R, paste this line, and press Enter:

   ```
   C:\StationKernel\jre\bin\javaw.exe --enable-native-access=ALL-UNNAMED -Dstation.home=C:\StationKernel -jar C:\StationKernel\station-kernel.jar
   ```

   The same line works in a Command Prompt. `javaw.exe` runs with no window. To see the console instead, type the line with `java.exe` in place of `javaw.exe` in a Command Prompt and leave that window open.
4. Within a few seconds Edge opens `http://127.0.0.1:4002` and shows the **Setup** page, because no server URL is saved yet. Chrome opens if Edge is not installed.
   - If no browser opens, open Edge at `http://127.0.0.1:4002` yourself and write that down.
   - If Internet Explorer opens, the station has neither Edge nor Chrome. The pages do not work there: the layout is broken and the lists stay empty. Write that down and stop.
   - If the page does not load, open `C:\StationKernel\state\kernel.log`. If there is no `state` folder, Java did not start: run the `java.exe` form in a Command Prompt and note the error.
5. Fill in Setup:
   - **Server URL:** the laptop URL from section 1, for example `http://192.168.1.20:4000`.
   - **Station id:** `1`. It must be a number from 1 to 999 that no other station uses.
   - **UP:** click **Test connection** first so the list fills from the server, then choose `UP-Villa Rica`. The station only receives the products and labels of this UP, and it does not sync until one is chosen.
   - **Sync:** leave automatic sync ticked and the interval at 10 seconds. The waits of "about 10 seconds" in this document assume that. Section 12c tests the other settings.
   - **Scale:** the COM port, baud rate, framing and line delimiter that worked with the bridge. Leave **Read timeout (ms)** at 1000.
   - **Printer:** leave **Connection** on **Serial (COM port)** and enter the COM port, baud rate, framing and flow control that worked with the bridge. Set **Resolution** to the printer's head: its configuration label shows `12/MM` for 300 dpi and `8/MM` for 203 dpi. Leave **Text font** on Swiss 721 and **Move right** and **Move down** at 0. Section 5b covers the rest.
6. Click **Test connection**. It should say `Connection OK`. If it fails, check the firewall rule and the IP address before going on.
7. Click **Save**. If a COM port is wrong or busy, the Windows error shows next to the field and the page keeps working. Fix the port and save again. A station id such as `station-1` is refused with `Station id must be a number from 1 to 999, different on every station`.
8. Click **Home**. It shows "Waiting for first sync".

To stop a kernel started with `javaw.exe`: open Task Manager, go to **Details**, select `javaw.exe` and click **End task**. A kernel started with `java.exe` stops with Ctrl+C in its window.

The kernel has code to start itself after Windows login, but it is switched off and Setup does not show it, because that code has never run on Windows. It is not part of this test.

## 3. Station: Support and Database pages

1. Open **Support** in a second browser tab and keep it open for the rest of the test.
2. Support should show:
   - Module version: `none`;
   - Connection: `online`;
   - Server URL: the laptop URL;
   - Station id: `1`;
   - UP: `VILLARICA`;
   - Waiting to upload: `0`;
   - Station folder: `C:\StationKernel`;
   - Java: a 25 version and its vendor;
   - Operating system: Windows 10 and its version;
   - SQLite: a version and the path `C:\Windows\System32\winsqlite3.dll`;
   - SQLite JSON functions: `available`;
   - Kernel log: the last 200 lines of `C:\StationKernel\state\kernel.log`, including `station kernel listening on http://127.0.0.1:4002`.
3. Write down the Java, Operating system, SQLite and SQLite JSON functions values and send them back.
4. If SQLite JSON functions says `missing`, carry on. Release v5 will then be rejected at self-check in section 12, which is the expected safe outcome. Report it.
5. Click **Database tables**. The Database page (`/support/db`) lists every table in the station database with its row count. It is read only. After the first sync, it shows `synced_products` and `synced_labels` (only this UP's rows), `synced_plants` (1 row, this station's UP), `synced_allergens` (5 rows) and `synced_product_allergens` (the pairs for this UP's products), plus the kernel's own tables, among them `kernel_outbox`. Click a table name to see its first 200 rows.

## 4. Release v1: first install

Laptop: on Releases, click **Publish** on the `v1` row. "Published" changes to `v1`.

Operator should see:

- Within about 15 seconds the waiting page turns into the **Print** page with no click.
- The header shows `v1`, `online` and `synced <time>`.
- The menu shows Print, Products, Labels and Support. There is no Print history.
- The weight updates every second, and Scale and Printer show their status.

Operator should not see: an error page, a blank page, or a spinner.

Support should show:

- Module version `v1`, and a UI hash.
- Data version: a number and the UP, as in `<number>-VILLARICA`.
- Update history: `installed v1`, then `switched v1 first install`.

Laptop: reload Releases. The Stations table shows station `1` running `v1`.

v1 is now in its 5-minute probation. Sections 5 and 6 take about that long, so do them now. Do not publish v2-bad-check in section 7 until 5 minutes have passed since v1 went live. A release published during probation waits, and section 7 then behaves differently.

## 5. Scale and printer: first real print

1. Put a box on the scale. The weight changes on the Print page within a second. It shows `● stable` even while the weight is still moving, because the kernel marks every reading as stable ([SCALE.md](SCALE.md#stability)), so wait until the number stops changing. The **Print** button stays disabled while the weight is zero.
2. Pick product `52000 OVENGOLD ROASTED TURKEY BREAST`, then label `BX01`. The Label list only holds the labels assigned to that product at this UP, and the line above Product names the UP. The lot is prefilled with today's date. The preview shows the label.
3. Click **Print**.
   - The Zebra prints the label.
   - The page says `Printed box <n>, <weight> lb.`
   - The printed net weight matches the scale.
4. Print a second box. The box number goes up by one.

If nothing prints, check Setup's printer port and Support before going on. Every later step depends on a working print.

## 5a. Send test ZPL

Support has a **Send test ZPL** box. It sends whatever is pasted to the printer. The only change is the shift from Setup (**Move right** and **Move down**), added after each `^XA`. It saves nothing, records no box or pallet, and works with no module loaded.

1. Open **Support** and scroll to **Send test ZPL**. The line above the box shows the printer status.
2. Paste this and click **Send to printer**:

   ```
   ^XA
   ^FO50,50^BY2,3,100^BCN,100,N,N,N,D^FD(01)90012345678908(3202)002741(10)LOT1^FS
   ^FO50,220^BXN,6,200,,,,_^FD_10190012345678908320200274110LOT1^FS
   ^XZ
   ```

   - The page says `Sent <n> characters to the printer` and keeps the text in the box.
   - The Zebra prints one label with a barcode and a DataMatrix.
3. Scan the barcode with an app that shows GS1 fields one by one. It reads `(01)`, `(3202)` and `(10)` as three fields. The DataMatrix reads the same three fields.
4. With the printer cable unplugged or the port wrong, the page says `Not sent:` and the reason.

[BARCODES.md](BARCODES.md) lists more ZPL worth trying here.

## 5b. Printer settings: ruler, calibration and font

[PRINTER.md](PRINTER.md) explains each setting.

1. Station: open **Setup**. Set **Connection** to **Network (IP address)**. The COM port, baud, framing and flow control fields hide, and an **IP address** field shows with a note that port 9100 is used unless another is typed. Set **Connection** back to **Serial (COM port)** and reload the page without saving.
2. Station: on **Support**, click **Print ruler**. The Zebra prints a ruler with ticks every 10 dots, numbered every 100. It is sized for the Resolution on Setup: 1248 × 600 dots at 300 dpi, 844 × 406 at 203 dpi.
3. Read the numbers at the label edges and work out **Move right** and **Move down** as the text above the ZPL box on Support explains. Enter them on Setup, save, and print the ruler again. The 0 marks now sit on the left and top edges. Write down both values.
4. Station: open **Labels** and click **Print calibration label**. The page says `Printing the calibration label.` and the Zebra prints `HAMBURG 0123 Wim` at three sizes, each with lines under it, at its cap height and at its end. Text that sits on its lines prints as designed. Write down any size where it does not.
5. Station: on Setup, set **Text font** to **Zebra font 0** and save. Print a box. The text is narrower and bolder than the preview, and no line runs past where the preview ends. Set **Text font** back to Swiss 721 and save.
6. Optional, Mac: build the module and start a dev kernel as in the README, with `--dev --server-url=http://192.168.1.20:4000 --station-id=2`. On its Setup choose the same UP, set Resolution to 203 dpi and Text font to Zebra font 0, save, and print a box with `BX01` (4 × 3 in). Open `http://127.0.0.1:4002/kernel/dev/hardware`. The newest label's ZPL holds `^PW812^LL609`, and its text fields use `^A0N`. At 300 dpi and Swiss 721 the same label holds `^PW1200^LL900` and `^A@N,...,E:TT0003M_.TTF`.

## 6. Product change synced to the station

1. Laptop: open `http://localhost:4000/admin/products`, click **Edit** on `52000`, change the description to `OVENGOLD ROASTED TURKEY BREAST TEST`, and click **Save**.
2. Station: open **Products**. Within about 10 seconds the new description shows. Reload the page if it was already open.
3. Station: open **Print**. The product list shows the new description, and the selected product stays selected.
4. Support should show: the number in Data version two higher than before (saving a product counts as two changes), and a new Last sync time.
5. Laptop: change the description back and save. The station picks that up as well.

## 7. Release v2-bad-check: rejected at self-check

This release has a Print history page that throws when it renders. It must never reach the operator.

Laptop: click **Publish** on `v2-bad-check`.

Operator should see: nothing new. The header stays `v1`, and the menu has no Print history. Keep using the Print page during the step: select products and print a box.

Operator should not see: a reload, an error, or a Print history entry.

Support should show:

- Module version still `v1`.
- Update history: `rejected v2-bad-check` with a reason that names `/history`.

Laptop: Stations table: station `1` still runs `v1`.

## 8. Release v2-bad-runtime: goes live, then rolls back by itself

This release passes its checks, but every print hits a fault built into the module. Five module errors within 60 seconds during probation roll it back. A real printer problem (offline, out of paper, wrong port) is not a module error and never rolls a release back.

Laptop: click **Publish** on `v2-bad-runtime`.

Operator should see:

1. Within about 15 seconds, once nobody has touched the page for 5 seconds, the page reloads by itself. The product, label and lot stay selected.
2. The header shows `v2-bad-runtime`, and the menu now has **Print history**.
3. With a box on the scale, click **Print**. Nothing prints and the page does not change: it shows no message, because the kernel's error answer (status 500) is not displayed.
4. Click **Print** four more times within one minute. Each time the result is the same.
5. After the fifth, do not touch the page. Within about 10 seconds it reloads by itself. The header shows `v1` and Print history is gone from the menu.
6. Click **Print**. The label prints.

Do steps 3 and 4 within 5 minutes of the switch. After 5 minutes probation is over and errors no longer roll back.

Each failed print uses up a box serial. The next label that prints skips five serials, which is expected.

Operator should not see: a blank page.

Support should show:

- Module version `v1`.
- Update history: `installed v2-bad-runtime`, `switched v2-bad-runtime from v1`, then `rolled_back v2-bad-runtime` with the reason `5 errors in 60 s, last: ...`.
- Schema version `v2-bad-runtime`. The print history table stays after the rollback, because migrations are never undone.

Laptop: Stations table: station `1` runs `v1`. "Published" still says `v2-bad-runtime`, but the station never loads a rolled-back version again.

## 9. Release v2: add a page and a table

Laptop: click **Publish** on `v2`.

Operator should see:

1. A silent reload within about 15 seconds. The header shows `v2`, and the menu has **Print history**.
2. Print one box. It prints, and the message shows the box number.
3. Open **Print history**. The box you just printed is the first row.

Operator should not see: an error, or a reload while they are typing. To check that, type slowly in the Lot field just after clicking Publish. The page waits until you stop for 5 seconds.

Support should show:

- Module version `v2`.
- Update history: `installed v2`, `switched v2 from v1`, and 5 minutes later `retired v1 after probation of v2`.
- Database page: `m_print_history` with one row per print since v2.

Wait for the `retired` row before going on.

## 10. Release v3: remove the page

Station: leave the browser on the **Print history** page.

Laptop: click **Publish** on `v3`.

Operator should see:

1. Within about 15 seconds the Print history page reloads and lands on the **Print** page.
2. The header shows `v3`, and the menu has no Print history.
3. Typing `http://127.0.0.1:4002/history` in the address bar also lands on Print.
4. Printing works.

Operator should not see: a 404, an error page, or a blank page.

Support should show: Module version `v3`, `switched v3 from v2`, and 5 minutes later `retired v2 after probation of v3`.

Wait for the `retired` row before going on.

## 11. Release v4: remove the table

v4's migration drops the table v2 created, so v4 is rejected on a station that never installed v2. Keep to the order of this script.

Laptop: click **Publish** on `v4`.

Operator should see: one silent reload, and the header shows `v4`. Nothing else changes, and printing works.

Support should show:

- Module version `v4`.
- Schema version `v4`.
- `switched v4 from v3`, and 5 minutes later `retired v3 after probation of v4`.
- Database page: `m_print_history` is gone.

Wait for the `retired` row before going on.

## 12. Release v5: synced tables and allergens

The server sends every table in its synced list to the station, and the station stores each one as `synced_<name>`. v5's Products page joins three of them to show each product's allergens.

Laptop: click **Publish** on `v5`.

Operator should see:

1. A silent reload within about 15 seconds. The header shows `v5`.
2. **Products** has a new **Allergens** column. `162760 FRENCH ONION DIP 12OZ` shows Milk and Soy, `52143 STRASSBURGER LIVERWURST` shows Mustard, and `52000` shows nothing.
3. Printing works.

Support should show: Module version `v5`, `switched v5 from v4`, and 5 minutes later `retired v4 after probation of v5`.

If Support said SQLite JSON functions are `missing` in section 3, expect instead: no reload, the header stays `v4`, and Support shows `rejected v5` with a reason that names `/products`. Write down the reason and skip to section 13.

Now change allergen data on the server:

1. Laptop: open `http://localhost:4000/admin/allergens`. In the form under the table, type Code `MILK` and Name `Milk TEST`, and click **Add or rename**.
2. Station: within about 10 seconds, reload **Products**. `162760` shows Milk TEST and Soy.
3. Laptop: under **Allergens per product**, tick **Mustard** on the `52000` row and click that row's **Save**.
4. Station: reload **Products**. `52000` shows Mustard.
5. Support should show: the Data version two higher than before.
6. Laptop: rename `MILK` back to `Milk` and untick Mustard on `52000`. The station follows.

Wait for the `retired v4` row before going on.

## 12a. Release v6: pallets and upload

Laptop: click **Publish** on `v6`. The station reloads within about 15 seconds and the header shows `v6`. The Print page now has a **Pallet** panel under the preview, and the Label list holds box labels only.

1. Station: pick product `52000`, label `BX01`, and print three boxes. The Pallet panel shows the product, the lot, `3 boxes` and the net total.
2. Pick another product and click **Print**. The page refuses and says a pallet is open for 52000. One pallet holds one product and one lot.
3. Pick `52000` again and click **Print pallet label**. The Zebra prints the pallet label with the box count and the net total. The page says `Pallet <SSCC> closed: 3 boxes, ...`, and the pallet moves to the table under the panel.
4. Laptop: open **Transactions** within about 15 seconds. The pallet is listed with its SSCC, `VILLARICA · 1`, product, lot, 3 boxes and the net weight. Click it to see the three box labels.
5. Laptop: open **Workstations**. Workstation `1` is listed with its UP, module version, last sync and `0` waiting to upload.
6. Offline check: stop the server, print two boxes and the pallet label. The Pallet panel says `Pallets waiting to upload: 1`, and so does Support. Start the server again. Within about 15 seconds the count goes back to 0 and the pallet is on Transactions.

Boxes on an open pallet are not sent. A pallet goes to the server only after its pallet label has printed, and it is sent once.

## 12b. Products and labels by UP

1. Laptop: open **Products** and edit `52013`. In the UPs table, untick `UP-Villa Rica` and save. After about 15 seconds, reload the station's Print page. The Product list no longer has 52013.
2. Tick it again, type `2.5` under Box tare on the `UP-Villa Rica` row, and save. On the station, open Support > **Database tables** > `synced_products` after about 15 seconds. The row for 52013 has `"boxTare":2.5`. The station's Products page has no tare column. A station at another UP still gets the product's normal value.
3. Laptop: open **Labels**, edit `BX04`, set its UPs to one that is not Villa Rica, and save. After the next sync, reload the station's Print page: `BX04` leaves the Label list for every product.
4. Station: on Setup, choose another UP and save. After the next sync the Print page names the new UP and lists that UP's products.
5. Station: open Support. Data version ends with the UP code, as in `<number>-MALVERN`. Laptop: Workstations shows the same UP for workstation `1`.
6. Put things back, because the next sections need them: on Setup choose `UP-Villa Rica` and save, and on the laptop set the UPs of `BX04` to **All UPs** and clear the Box tare typed for 52013.

The kernel refuses data whose version does not end with its own UP, and it empties its copy as soon as the saved UP no longer matches, before it contacts the server. The UP list on Setup comes from the server, so the UP can only be changed while the server is reachable.

## 12b-1. Image on a label (release v7)

Laptop: once Support shows `retired v5 after probation of v6`, click **Publish** on `v7` on Releases. The station reloads within about 15 seconds and the header shows `v7`. Sections 12b-1 to 12b-4 need it.

The first box printed in these sections opens a pallet. To print another product or lot after that, click **Print pallet label** first.

1. Laptop: open `http://localhost:4000/admin/labels`, edit `BX01`, and under **Images** click **Add image**. Choose `usda-meat.png`.
   - The mark appears on the layout and in the Images table.
2. Drag it to a free spot, set **Width (%)** to 20, and click **Save**.
3. Station: after the next sync (or **Sync now** on Setup), open **Print** and pick a product that uses the label.
   - The label preview shows the mark.
4. Print a box.
   - The label prints with the mark where it was placed. The text inside the mark is readable.

[LABEL-IMAGES.md](LABEL-IMAGES.md) lists what to check if the mark prints slowly or badly.

## 12b-2. Label sizes (release v7)

1. Laptop: open `http://localhost:4000/admin/label-sizes`. The list shows 4 × 2, 4 × 3, 4 × 5, 4 × 6 and 5 × 3.
2. Enter width `3` and height `2.5` and click **Add size**. `3 × 2.5 in` appears in the list.
3. Click **Delete** on `4 × 3 in`. The page refuses and says how many labels use it.
4. Open a label in the designer. **Label size** offers the new size, and the layout takes its shape when it is chosen.
5. Save a label with the new size and print it on a station that runs `v7`. The label prints at that size without a new release.
6. In the designer, set **Printer** above the layout to `203 dpi`. Barcode bars and the DataMatrix may change width a little, because they snap to whole printer dots; nothing else moves. The choice changes only the preview and is remembered by the browser. Each station prints at the Resolution on its own Setup page.

## 12b-3. Label and item direction (release v7)

1. Laptop: open a label in the designer. **Show as printed** is not offered above the layout while the label is horizontal.
2. Set **Direction** (next to **Label size**) to **Vertical**. The layout turns on its side: a `4 × 6 in` label is drawn 6 wide and 4 tall. **Show as printed** appears above the layout.
3. Tick **Show as printed**. The layout turns a quarter turn clockwise and shows the label as it leaves the printer, 4 wide and 6 tall. Drag an item: it follows the mouse. Untick it again.
4. Select an item. Set its **Direction** to **Top to bottom**. The item turns and its top left corner stays at the same Left and Top.
5. Save, sync a station on `v7` and print. On a vertical label the top of the design comes out along the right edge of the label as it leaves the printer, as **Show as printed** draws it. The dev kernel from section 5b shows the ZPL: on a vertical label, upright text uses `^A@R` (`^A0R` with font 0) and an upright barcode `^BCR`.

Not yet tried on a printer: where the Zebra places turned text, barcodes and pictures. Check the first print against the screen.

## 12b-4. Point sizes and the new text items (release v7)

1. Laptop: open a label in the designer and tick **Prod ID**, **Net wt. lbs** and **Weight**. They show `PROD ID`, `NET WT. LBS` and the weight as a number.
2. Select one of them. **Text size** shows `12`. Pick `24` and the text doubles in height.
3. Set **Direction** on any of the three, as for other items.
4. Save, sync a station on `v7` and print.

## 12c. Sync settings and Sync now

1. Station: open **Setup**. In **Sync**, untick **Sync with the server automatically**, set **Every** to `5` and `hours`, and click **Save**.
2. Station: open **Support**. **Automatic sync** shows `off`. Note the **Last sync** time.
3. Laptop: change the description of a product of this station's UP and save.
4. Station: wait 30 seconds and reload **Products**. The old description still shows, and **Last sync** on Support has not changed.
5. Station: on **Setup**, click **Sync now**. It says `Synced. Data version <n>-<UP>`. **Products** shows the new description.
6. Laptop: stop the server. Station: click **Sync now**. It says `Sync failed:` with the reason. Start the server again.
7. Station: tick automatic sync again and click **Save**. Support shows `every 5 hours`. Change a product on the laptop: the station does not pick it up by itself, and **Sync now** does.
8. Station: set **Every** to `2` and `seconds` and click **Save**. The page refuses it with `Sync interval must be at least 5 seconds`.
9. Station: set **Every** back to `10` and `seconds` and click **Save**, so the rest of this document's timings hold.

With automatic sync off, a station that has never received a release stays on "Waiting for first sync" until someone presses **Sync now**.

## 13. Roll back from the Releases page

Sections 7 and 8 covered the two automatic rollback paths. This one is manual: **Roll back to** republishes an older build under a new, higher release number, so the station takes it as a normal update.

1. Laptop: once Support shows `retired v6 after probation of v7`, click **Roll back to** on the `v4` row. A new row `v4-r10` appears, and "Published" changes to `v4-r10`.
2. Operator should see: a silent reload. The header shows `v4-r10`, Products has no Allergens column, and the Print page has no Pallet panel. Printing works.
3. Support should show: `installed v4-r10`, `switched v4-r10 from v7`, and 5 minutes later `retired v7 ...`.
4. After the `retired` row, click **Roll back to** on the `v5` row. The station moves to `v5-r11` the same way, and the Allergens column is back.

Wait for the `retired v4-r10` row before going on.

## 14. One-step publish from the Mac

This builds a release on the Mac, uploads it to the laptop's server and publishes it, all from one Maven command. The station takes it like any other release.

1. Mac: in the `poc-live-v2` folder, with the laptop URL from section 1, run:

   ```
   mvn -pl station-module -am package -DskipTests -Drelease=v5 -Dpublish.server=http://192.168.1.20:4000
   ```

   It ends with `Published release wip-v5-<date>-<time> (sequence 12) to http://192.168.1.20:4000`. If it prints `PUBLISH FAILED: cannot reach ...`, check that the Mac reaches the laptop on port 4000.
2. Laptop: reload Releases. A row starting `wip-v5-` with sequence 12 is listed, and "Published" shows the same name.
3. Operator should see: a silent reload within about 15 seconds, and the header shows the `wip-v5-...` name. Products still shows allergens.
4. Support should show: `installed wip-v5-...`, `switched wip-v5-... from v5-r11`.
5. Mac: after the `retired v5-r11 ...` row, run the same command again. It reports a new `wip-v5-...` name with sequence 13, and within about 15 seconds the station switches to it. Each run gets its own name from the build time, because the server refuses a name that was already published.
6. Laptop: after the next `retired` row, on Releases, under **Upload a release**, choose `releases\v7.zip` (in `poc-live-v2-server`, or `server\releases` when run from IntelliJ), type the name `v8`, leave **Publish** ticked and click **Upload**. The page reloads with a `v8` row whose sequence is one higher than the last, and "Published" shows `v8`. Within about 15 seconds the station switches to `v8`.
7. Upload the same zip again as `v8`. The page refuses it, because `v8` was published before. A rebuilt module always needs a new name.

## 15. Optional: remove the allergen tables and add them back

This needs a server code change and a restart, so the server must run from IntelliJ (section 1, option A). Skip it if the server runs from `server.jar`.

1. Laptop: in IntelliJ, open `server/src/main/java/com/boarshead/live/server/data/SyncedTables.java`. Comment out the two lines `new Table("allergens", "code"),` and `new Table("product_allergens", "id"));`, and end the `plants` line with `);` in place of its comma. Restart **ServerApplication**.
2. Station: within about 10 seconds:
   - **Products** shows "Allergens are not synced to this station." and the Allergens column is empty. No error page.
   - The Database page no longer lists `synced_allergens` or `synced_product_allergens`.
   - Support shows a higher Data version.
3. Laptop: put the two lines back and restart **ServerApplication**.
4. Station: within about 10 seconds the two tables are back on the Database page, and Products shows allergens again.

Put the lines back before any server reset.

## 16. Offline behaviour

1. Laptop: stop the server (the Stop button in IntelliJ, or Ctrl+C in its Command Prompt).
2. Station: within about 10 seconds Support shows `offline since <time>`. The Print page still prints, and Products still shows data.
3. Laptop: start the server again. Within about 10 seconds Support shows `online` again.

## 17. Station restart

1. Station: stop the kernel (Task Manager > **Details** > `javaw.exe` > **End task**).
2. Start it again with the same line as in section 2.
3. A new browser tab opens. It may show "Starting…" briefly and then shows the last release with no click.
4. Support should show: the same module version as before, and the history and Setup values are unchanged.

## 18. Extra checks

- Product deleted: with product `52000` selected on the Print page, delete it on the laptop's Products page. After about 10 seconds, click **Print**. The page says "That product is no longer available" and clears the product. Add the product back afterwards, or reset as below.
- Old module versions freed: on the station, open `http://127.0.0.1:4002/support/status.json?gc=1`. `retiredLoaders` counts the versions retired or rolled back since the kernel started; `retiredLoadersAlive` should be 0 or 1. Write both down.
- Module folders: `C:\StationKernel\state\modules` holds only one or two version folders.

## Reset to run the test again

- Laptop: stop the server. Delete `server-data.mv.db` (in `poc-live-v2-server`, or in `server` when run from IntelliJ) and every `releases\*-r*.zip`, `releases\wip-*.zip` and `releases\v8.zip`.
- Station: stop the kernel and delete `C:\StationKernel\state`. Setup has to be filled in again.
- The firewall rule can stay for the next run. When you have finished testing, remove it, because the server has no login: `netsh advfirewall firewall delete rule name="poc-live-v2 4000"`, in a Command Prompt run as Administrator.
- The `jre` folders can stay.
- Restore the sleep and screen settings as described in "Before you start".
