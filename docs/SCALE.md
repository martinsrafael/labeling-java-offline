# poc-live-v2: scale

How the station reads weights from the scale and hands them to the print screen. What happens to a weight once the operator presses Print is in [PRINTER.md](PRINTER.md). How the kernel and module fit together in general is in [STATION-RUNTIME.md](STATION-RUNTIME.md).

## Where the weight goes

```
 scale ──COM──▶ kernel: ScaleReader ──▶ HardwareService.scale()
                                              │  ScaleReading (weight, lb, stable, status)
                                              ▼
                module: print page  ◀── browser asks /fragments/weight every 1 s
                   │ operator presses Print
                   ▼
                label is built and printed (PRINTER.md)
```

The kernel owns the scale. The module never sees the COM port; it calls `ModuleContext.hardware().scale()` and gets a `ScaleReading(weight, unit, stable, status, at)`.

## Settings

Set on the station's Setup page and stored by the kernel in `state\kernel.db` as JSON (`SerialSettings`). Changes apply on Save, without a restart.

| Field | Values | Default |
|---|---|---|
| Port | A COM port from the list, e.g. `COM4` | none |
| Baud | Any positive number | 9600 |
| Framing | Data bits (5 to 8), parity (`N`, `E`, `O`, `M`, `S`), stop bits (1 or 2): `8N1`, `7E1`, … | 8N1 |
| Line delimiter | `CRLF`, `CR`, `LF`, `AUTO` | CRLF |
| Read timeout (ms) | 50 to 10000 | 1000 |

## Opening the port

COM ports work on Windows only. The kernel calls `kernel32.dll` through Java's foreign function API (FFM), with no driver or DLL of its own. It opens `\\.\COMn` and sets:

- the baud rate, data bits, parity and stop bits from Setup, with parity checking on when parity isn't `N`;
- DTR and RTS on, with no flow control on the scale port;
- read timeouts so that a read returns as soon as one byte arrives, or after the read timeout with nothing.

A port can also be given as `usb:<VID>:<PID>[:<serial>]`, such as `usb:0403:6001:A10KXYZ`. The kernel then looks for the USB serial adapter with those ids, whatever COM number Windows gave it. The form is meant for adapters whose COM number changes, but the Setup page offers only COM names, so today it can't be chosen there.

## Reading

A thread named `scale-reader` keeps the port open for as long as the kernel runs. When a read fails it closes the port, waits 3 seconds and opens it again. Some USB drivers keep returning "no data" after the cable is pulled, so every 3 seconds without data the reader also checks that Windows still lists the port.

Bytes are cut into lines at the delimiter:

| Delimiter | A line ends at |
|---|---|
| `CRLF` | CR followed by LF |
| `CR` | CR |
| `LF` | LF |
| `AUTO` | CR or LF |

Any other value is read as `AUTO`. With `CR`, `LF` and `AUTO` empty lines are skipped. A line longer than 4096 bytes is cut there.

## From line to weight

Each line is matched against `^([+-]?)(\d+\.?\d*)\s*(lbs?|kg|g)?` after trimming spaces:

- Only pounds count. A line in `kg` or `g` means the scale is set up wrong, and it is not read as a weight. A line with no unit is taken as pounds.
- A number with no decimal point is read as hundredths: `3052` is 30.52 lb, while `30.52` and `30.52 lb` are 30.52 lb.
- The result is rounded to 2 decimals. A minus sign is kept, and a weight of 0 or less can't be printed.
- Anything after the unit is ignored. A `g` right after the number counts as grams, even in a word such as `30.52 GROSS`, so that line gives no weight.
- A line that doesn't start with a number, such as `ST,GS,+30.52lb`, or that has a space between the sign and the number, gives no weight.

## What the module sees

`scale()` returns the newest reading with one of these statuses:

| Status | Meaning |
|---|---|
| `ok` | The newest line is a weight and is less than 10 seconds old |
| `no data` | The newest line is not a weight, or it is more than 10 seconds old |
| `connecting` | The port is being opened |
| `not configured` | No scale port in Setup |
| `error: …` | The port failed; the kernel keeps retrying. The error stays until the next line arrives, even if the port has opened again |
| `error: COM ports need Windows` | The kernel runs on macOS or Linux |

The weight is a string with 2 decimals and the unit `lb`.

## Stability

The parser marks every weight it reads as stable. It doesn't look for a motion flag in the line. The print screen asks for a fresh weight every second, and the Print button works on any positive weight from the last 10 seconds. The operator presses Print. In production the label will always print by itself once the weight is stable. That is still to be built, in the module, by comparing consecutive `scale()` readings; see [WEIGHT-STATION-UI.md](WEIGHT-STATION-UI.md#decisions-needed).

## Problems and causes

| What you see | Likely cause |
|---|---|
| Weight 10 or 100 times too small or too big | The scale sends no decimal point, so the station reads hundredths |
| Scale shows `no data` with the scale on | Wrong delimiter, baud or framing, the scale sends kg, or its line starts with text |
| Scale shows `error: COM ports need Windows` | The kernel runs on macOS or Linux; use the dev station's simulated scale |
| Scale shows `error: Cannot open COMn` | Wrong port, the adapter is unplugged, or another program has the port open |

## Where the code is

| What | File |
|---|---|
| Module API | `station-module-api/…/api/Hardware.java`, `ScaleReading.java`, `PrinterState.java` |
| Settings record | `station-kernel/…/kernel/state/SerialSettings.java` |
| Setup page | `station-kernel/…/kernel/web/SetupPage.java`, `templates/setup.html` |
| Scale reading | `station-kernel/…/kernel/hardware/ScaleReader.java`, `LineAssembler.java`, `WeightLineParser.java` |
| Windows serial | `WindowsSerialPort.java`, `WindowsPorts.java`, `WindowsNative.java`, `SerialPorts.java`, `UsbSpec.java` |
| Scale state for the module | `HardwareService.java` |
| Print screen | `station-module/…/module/pages/PrintPage.java`, `StationPrinter.java` |
| Simulated devices | `station-kernel/…/kernel/hardware/SimulatedHardware.java` |
