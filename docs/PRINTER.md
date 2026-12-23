# poc-live-v2: printer

How the station turns a weight into a label, what the printer resolution (203 or 300 dpi) changes, and how the label reaches a Zebra printer over a COM port or the network. How the weight is read is in [SCALE.md](SCALE.md). Barcode details are in [BARCODES.md](BARCODES.md), and images in [LABEL-IMAGES.md](LABEL-IMAGES.md).

## The path from Print to paper

```
 module: print page, operator presses Print (weight from SCALE.md)
                   │
                LabelDataFactory  → values (name, NET WT, dates, lot, serial, GS1 data)
                LabelRenderer     → ZPL, sized for the station's dpi and font
                   │ hardware().print(zpl)
                   ▼
 kernel: GatedHardware → HardwareService.print → PrintOffset (^LS/^LT)
                   │ ZPL as ISO-8859-1 bytes
                   ├──COM──▶ SerialPrinter  ──▶ printer
                   └──TCP──▶ NetworkPrinter ──▶ printer (port 9100)
```

The kernel owns the printer. The module never sees a COM port or a socket. It gets these through `ModuleContext.hardware()`:

| Method | Returns |
|---|---|
| `printer()` | `PrinterState(status, detail)` |
| `print(zpl)` | Sends one label; throws `IOException` if it fails |
| `printerDpi()` | 203 or 300, from Setup |
| `printerFont()` | `E:TT0003M_.TTF` (Swiss 721) or `0` (Zebra font 0), from Setup |

The calls pass through a wrapper, `GatedHardware` in `KernelModuleContext`, which blocks `print` while a new module version is being checked. Each method in the `Hardware` interface has to be passed through there. A method that isn't keeps its default value, so the module would see 300 dpi and Swiss 721 whatever Setup says. `GatedHardwareTest` fails if one is missing.

`printerDpi()` and `printerFont()` are default methods in the API, so a module also runs on an older kernel. The module calls them through `StationPrinter`, which falls back to 300 dpi and Swiss 721 when the kernel doesn't have them.

## Settings

Set on the station's Setup page and stored by the kernel in `state\kernel.db` as JSON (`SerialSettings`). Changes apply on Save, without a restart.

| Field | Values | Default |
|---|---|---|
| Connection | Serial (COM port) or Network (IP address) | Serial |
| Port | Serial only: a COM port from the list | none |
| IP address | Network only: `192.168.1.50`, or `192.168.1.50:<port>` for another port | port 9100 |
| Baud, Framing | Serial only, same choices as the scale | 9600, 8N1 |
| Flow control | Serial only: `none`, `xon/xoff`, `rts/cts` | none |
| Resolution | 300 dpi or 203 dpi | 300 |
| Text font | Swiss 721 TrueType, or Zebra font 0 | Swiss 721 |
| Move right (dots) | −400 to 400 | 0 |
| Move down (dots) | −120 to 120 | 0 |

A network printer is stored in the same `port` field as `tcp:<host>[:port]`. Settings saved by an older kernel have no resolution or font, and load as 300 dpi and Swiss 721.

Changing printers, for example to a backup, is done here: pick the connection, port or address, resolution and font of the other printer and Save. Move right and Move down belong to one printer, so measure them again with the ruler after a switch.

## Building the label

### Data

`LabelDataFactory` fills one value for each field a label can show, for example `Product name`, `Net weight` (`NET WT 30.52 LB`), `Weight` (`30.52`), `Use by date`, `Lot`, `Box serial`, and the barcode data. The GS1 data is built in `Zpl`: GTIN (01), net weight in pounds with 2 decimals (3202) and lot (10) on a box label; SSCC (00), GTIN (02) and count (37) on a pallet label. `Zpl` can also add a date (17 or 15) and a serial (21), but `LabelDataFactory` leaves both empty today.

### Size and resolution

A label size is text such as `4 × 5 in`: width first, then length. The width runs across the print head, and the length runs in the direction the paper feeds. A roll that is 4 in wide with labels 5 in long needs `4 × 5 in`. With `5 × 4 in` the label is wider than the paper, and the right side is lost.

Every measure on the label becomes printer dots:

```
dots = round(inches × dpi)
```

The label starts with `^XA^CI27^PW<width dots>^LL<length dots>`.

| Size | 203 dpi | 300 dpi |
|---|---|---|
| 4 × 5 in | `^PW812^LL1015` | `^PW1200^LL1500` |
| 4 × 6 in | `^PW812^LL1218` | `^PW1200^LL1800` |
| 4 × 3 in | `^PW812^LL609` | `^PW1200^LL900` |
| 2.25 × 1.5 in | `^PW457^LL305` | `^PW675^LL450` |

The designer stores each item's position and size as a percentage of the label, so they turn into dots at whatever resolution the station has.

A vertical label is designed lying on its side, as the operator reads it, and the renderer turns it a quarter turn clockwise for printing. Its `^PW` and `^LL` stay those of the paper.

### Text

#### Size

The named sizes S, M, L and XL are 3.4%, 4.4%, 6.2% and 8.5% of the label width as the designer shows it, so of the longer side on a `4 × 5 in` vertical label. A number is a point size, 72 points to the inch: `dots = points ÷ 72 × dpi`. Both come out the same physical size at 203 and 300 dpi.

#### Font

The station's Text font setting picks one of two:

| Setting | ZPL for each line | Needs |
|---|---|---|
| Swiss 721 TrueType | `^A@N,h,h,E:TT0003M_.TTF` | `E:TT0003M_.TTF` on the printer |
| Zebra font 0 | `^A0N,h,h` | Nothing; every Zebra has it |

`h` is the font size in dots. The letter after `^A@` or `^A0` is the rotation: `N` 0°, `R` 90°, `I` 180°, `B` 270°.

Swiss 721 has the same character widths as Helvetica. The designer draws with Arimo, a free font with Helvetica widths, and the station measures each line with Arimo too. So with Swiss 721, text breaks and ends where the designer shows it. Font 0 is narrower and bolder, so the same text ends a little earlier than in the designer, but never later. A printer that doesn't have the font file falls back to its bitmap font A, which prints blocky and evenly spaced.

#### Placement

Each line is placed with `^FT`, which sets the start of the text's baseline. The baseline is worked out from Arimo's ascent and descent, so the text sits where the designer draws it. A line that is too long for the room left on the label is cut short.

#### Bold

Bold text prints twice, 2 dots apart along the line, which is 0.17 mm at 300 dpi and 0.25 mm at 203 dpi.

#### White on black

Text on a dark background gets a filled box drawn after it with `^FR`, which inverts the text inside it.

Two values are still assumptions until checked on paper with the calibration label: the font height equals the font size (`HEIGHT_PER_EM = 1.0` in `LabelFont`), and TT0003M_ has exactly Helvetica's widths.

### Barcodes and images

| Item | ZPL | Notes |
|---|---|---|
| GS1-128 | `^BY<module>,3,<height>^BC<rotation>,<height>,N,N,N,D` | In mode D the printer adds FNC1 and picks the Code 128 subsets. The module width is a whole number of dots, 1 to 4; the renderer picks the widest that fits the box, so at 203 dpi the barcode often comes out narrower than its box. The text under the bars is a separate text field in the station's Text font. |
| GS1 DataMatrix | `^BX<rotation>,<element>,200,,,,_` | `_1` is FNC1. Each square is a whole number of dots, up to 20. |
| Image | `^GFA,…` | One bit per dot, as ZPL-compressed hex. See [LABEL-IMAGES.md](LABEL-IMAGES.md). |

### Characters

Every label starts with `^CI27` (Windows code page 1252), and the kernel sends ISO-8859-1 bytes, so accented letters such as `é` print. Characters outside ISO-8859-1, such as `€`, `™` and curly quotes, go out as `?`. `^` and `~` are removed from field data, because the printer would read them as commands.

## What the resolution changes

The resolution in Setup must match the printer. The printer's configuration label shows it: `RESOLUTION: 8/MM` is 203 dpi and `12/MM` is 300 dpi.

| | 203 dpi | 300 dpi |
|---|---|---|
| Dots per mm | 8 | 12 |
| One dot | 0.125 mm | 0.085 mm |
| 4 in label width | 812 dots | 1200 dots |
| Thinnest barcode bar | 0.125 mm | 0.085 mm |
| Move right / Move down | 8 dots per mm | 12 dots per mm |
| Print ruler | 844 × 406 dots | 1248 × 600 dots |

Text, positions and label sizes come out the same physical size on both. What does change:

- Barcode bars and DataMatrix squares must be whole dots, so a barcode can end up narrower at 203 dpi. On the seed box label (BX01, 4 × 3 in), with a 6-digit lot the GS1-128 barcode fills 92% of its box at 300 dpi and 68% at 203 dpi. It hasn't been scanned on a real 203 dpi print yet.
- Shift values count dots, so a shift measured on a 300 dpi printer moves a 203 dpi printer's label about 1.5 times as far.

The designer has a **Printer: 300 dpi / 203 dpi** choice that changes only the preview, so you can see how barcodes snap at either resolution. A label has no resolution of its own; each station supplies it.

### When the setting is wrong

| Setup says | Printer is | What prints |
|---|---|---|
| 300 dpi | 203 dpi | About 1.5 times too big, cut off on the right and at the bottom |
| 203 dpi | 300 dpi | About two-thirds size, in the top left corner |

Only 203 and 300 dpi are supported. Any other value loads as 300.

## Sending to the printer

### Steps

1. The module calls `hardware().print(zpl)`.
2. `GatedHardware` refuses the call while a new module version is being checked.
3. `HardwareService.print` takes the print lock, so only one label is sent at a time, and sets the printer state to `busy`.
4. `PrintOffset` puts `^LS<-right>^LT<down>` after `^XA`. These go on every label, even at 0, because the printer keeps the last shift it was given.
5. The ZPL becomes ISO-8859-1 bytes and goes to the serial or network printer.
6. The state goes back to `ready`, or to `error` with the reason, and the module tells the operator the label did not print.

Success means all bytes left the PC. Neither transport asks the printer whether the label came out.

### Serial (COM port)

`SerialPrinter` opens the COM port for each label and closes it afterwards, so the port is free between prints:

1. Open `\\.\COMn` with the baud, framing and flow control from Setup.
2. Write the bytes in a loop. Each write may take up to 15 seconds. A write that sends nothing fails the print with "printer off, or flow control mismatch?".
3. Wait until Windows' output queue is empty, for up to 15 seconds, then close the port.

| Flow control | Windows setting | Printer setting |
|---|---|---|
| none | RTS on | No handshake |
| xon/xoff | Software flow control both ways, XON 0x11, XOFF 0x13 | XON/XOFF |
| rts/cts | RTS handshake, waits for CTS | Hardware (DTR/RTS) |

Baud, framing and flow control must match the printer's own serial settings, or the printer receives garbage or stops halfway.

#### Time on the wire

At 9600 baud 8N1 the port moves about 960 bytes a second. The seed box label (BX01, 4 × 3 in) at 203 dpi is 532 bytes, about 0.55 seconds. Text and barcodes stay small. An image can add several kilobytes even compressed, which adds seconds at 9600 baud.

### Network (IP address)

`NetworkPrinter` opens a TCP connection to the address for each label, port 9100 unless Setup gives another:

1. Connect, giving up after 3 seconds.
2. Write the bytes. If they haven't all been written after 15 seconds, the station closes the connection and the print fails with `printer at <address>:9100 stopped taking data for 15 s (paused, or out of paper?)`.
3. Close the connection.

Port 9100 is Zebra's raw port: what arrives there is read as ZPL. On the printer this needs a fixed IP address (or a DHCP reservation) and the raw port left at its default. The network is fast enough that the label size doesn't matter.

A connection that fails gives the operator the error, and the printer state reads `printer at <address>:9100 not reachable: …`.

### Printer state

| State | Meaning |
|---|---|
| `ready` | At the last Save or kernel start the TCP connection worked, or a COM port was set; or the last label went out |
| `busy` | A label is being sent |
| `offline` | Not configured, or a network printer that was not reachable at the last Save or kernel start |
| `error` | The last send failed, or the settings are wrong |

The state comes from the station's own attempts. A COM port is not opened until the first label, so a wrong or unplugged port shows `ready` until then. The kernel doesn't ask the printer for its status, so a printer that is out of paper, has its head open or is paused still shows `ready` until a send fails.

### A complete label

The seed box label (BX01, 4 × 3 in) at 203 dpi with Zebra font 0, as the dev station sent it. The line breaks and notes on the right are added here for reading; the station sends it as one line:

```
^XA^LS0^LT0                                     shift from Setup (added by the kernel)
^CI27^PW812^LL609                               code page 1252, 812 dots across, 609 down
^FT41,54^A0N,36,36^FDOVENGOLD ROASTED TURKEY BREAST^FS
^FT43,54^A0N,36,36^FDOVENGOLD ROASTED TURKEY BREAST^FS   bold: same text 2 dots further right
^FT41,109^A0N,28,28^FD52000^FS
^FT41,176^A0N,50,50^FDNET WT 1.00 LB^FS
^FT43,176^A0N,50,50^FDNET WT 1.00 LB^FS
^FT41,249^A0N,28,28^FDUSE BY^FS
^FT41,298^A0N,28,28^FD02/01/27^FS
^FT41,347^A0N,28,28^FDLOT 261218^FS
^FT41,389^A0N,28,28^FDS/N 261218-0002^FS
^FO173,475^BY2,3,85^BCN,85,N,N,N,D^FD(01)10042361000005(3202)000100(10)261218^FS
^FT186,578^A0N,21,21^FD(01)10042361000005(3202)000100(10)261218^FS   text under the bars
^XZ
```

## Lining the label up

Each printer feeds a little differently, so a label can land a few millimetres off. Move right and Move down shift everything on the label by that many dots. The kernel sends them as `^LS` and `^LT`, so labels and the module need no change.

To measure them:

1. On the station's Support page, press **Print ruler**. The ruler is sized for the station's resolution.
2. Read the numbers at the label's left and right edges, and at its top edge. If the 0 mark prints inside the label, count the gap to the edge as a negative number.
3. Move right = (number at the left edge + number at the right edge − label width in dots) ÷ 2, added to the current value.
4. Move down = the number at the top edge, added to the current value.
5. Enter them on Setup and Save.

The printer limits `^LT` to 120 dots each way, so Move down is limited to ±120 dots. That is 10 mm at 300 dpi and 15 mm at 203 dpi.

## Tools for checking

| Where | What it does |
|---|---|
| Support → **Send test ZPL** | Sends pasted ZPL to the printer, with the shift added |
| Support → **Print ruler** | Prints the ruler for the station's resolution |
| Labels → **Print calibration label** | Prints "HAMBURG 0123 Wim" at three sizes with baseline and cap-height lines, to check Swiss 721's height and width. It also deletes two old fonts (`LBLCOND`, `LBLCONDB`) left on the printer by earlier versions. Swiss 721 only |
| Dev station, `/kernel/dev/hardware` | Simulated scale and printer; shows the ZPL of the last 50 labels |
| [labelary.com](https://labelary.com/viewer.html) | Draws pasted ZPL; set the same dpi and size. Its fonts differ slightly from the printer's |

## Problems and causes

| What you see | Likely cause |
|---|---|
| Label too big, cut off on the right | Resolution set to 300 on a 203 dpi printer; or the size is `5 × 4` on 4 in paper |
| Label small, in the top left corner | Resolution set to 203 on a 300 dpi printer |
| Text blocky and evenly spaced | The printer lacks Swiss 721; set Text font to Zebra font 0 |
| Settings on Setup have no effect | The station runs an old kernel, or the module isn't the latest release (Support → Module version) |
| Printer `ready` but nothing prints | Printer paused, out of paper, head open, or not in ZPL mode |
| Label stops halfway or prints garbage (serial) | Baud, framing or flow control don't match the printer |
| `not reachable` (network) | Wrong IP, printer off, a different port, or a firewall between station and printer |
| Everything lands a few mm off | Measure Move right and Move down with the ruler |

## Where the code is

| What | File |
|---|---|
| Module API | `station-module-api/…/api/Hardware.java`, `ScaleReading.java`, `PrinterState.java` |
| Settings record | `station-kernel/…/kernel/state/SerialSettings.java` |
| Setup page | `station-kernel/…/kernel/web/SetupPage.java`, `templates/setup.html` |
| Windows serial | `WindowsSerialPort.java`, `WindowsPorts.java`, `WindowsNative.java`, `SerialPorts.java`, `UsbSpec.java` |
| Devices and print lock | `HardwareService.java` |
| Printers | `SerialPrinter.java`, `NetworkPrinter.java` |
| Shift and ruler | `PrintOffset.java` |
| Module's view of the hardware | `station-kernel/…/kernel/module/KernelModuleContext.java` (`GatedHardware`) |
| Print screen | `station-module/…/module/pages/PrintPage.java`, `StationPrinter.java` |
| Label values | `station-module/…/module/print/LabelDataFactory.java`, `Zpl.java` |
| ZPL | `LabelRenderer.java`, `LabelSpec.java`, `LabelFont.java`, `LabelGraphic.java` |
| Simulated devices | `station-kernel/…/kernel/hardware/SimulatedHardware.java` |
