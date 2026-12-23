# GS1-128 barcodes and GS1 DataMatrix on the Zebra printer

This document covers how the station produces a GS1-128 barcode and a GS1 DataMatrix, the 2D symbol that carries the same data, what the station already does, and what to check before relying on it.

The station does not draw either code. It sends the data as ZPL text and the Zebra printer draws the bars. No barcode library is needed for printing, and the station already works this way for both codes.

Nothing here was printed or scanned. The findings come from reading the code and the public documentation listed at the end.

## How it works today

The station module's `LabelRenderer` turns a label layout into one ZPL string and the kernel sends it to the printer over the serial port or the network. The server renders no ZPL: its designer draws the label in the browser from the values the server returns. A layout item of kind `bar` becomes a `^BC` command, and an item of kind `dm` becomes a `^BX` command. The data for both comes from `LabelDataFactory`, and `Zpl` formats it.

### GS1-128

GS1-128 is a Code 128 barcode that starts with the FNC1 character and carries GS1 application identifiers (AIs). The station prints it like this:

```
^FO60,300^BY2,3,120^BCN,120,N,N,N,D^FD(01)90012345678908(3202)002741(10)26121001^FS
```

- `^BY2,3,120` sets the thinnest bar to 2 dots. The renderer picks the largest width from 4 down to 1 that fits the item's box.
- `^BCN,120,N,N,N,D` is Code 128, 120 dots high, no printer-made text line, mode `D`.
- Mode `D` is Zebra's UCC/EAN mode. The printer adds the starting FNC1, removes the parentheses and spaces before encoding, and chooses the Code 128 subsets.
- The station prints its own text line under the bars with a second field, in the station's Text font, so the text size matches the designer.

What goes into the data:

| Label | Data | Notes |
|---|---|---|
| Box | `(01)` GTIN, 14 digits | |
| | `(3202)` net weight in pounds, 6 digits, 2 decimals | 27.41 lb is `002741` |
| | `(10)` lot, up to 20 characters | Last, because it has variable length |
| Pallet | `(00)` SSCC, 18 digits with check digit | |
| | `(02)` GTIN of the boxes on the pallet | |
| | `(37)` number of boxes on the pallet | Last, because it has variable length |

`Zpl.gs1Segments` can also add a date (`(15)` or `(17)`) and a serial (`(21)`), but `LabelDataFactory` passes both empty today.

### GS1 DataMatrix

The 2D item on the label is a GS1 DataMatrix. It holds the same fields as the GS1-128 barcode on the same label, so a scanner gets the same data from either one. The production Loftware labels do the same: one barcode string fills both the linear barcode and the `BarcodeDataMatrix` variable.

```
^FO888,36^BXN,13,200,,,,_^FD_10190012345678908320200274110LOT1^FS
```

- `^BXN,13,200` is a DataMatrix, each square 13 dots, quality 200 (ECC 200).
- The `_` in the seventh position names the escape character. Zebra's default is `_` on newer firmware and `~` on older, so the station always sets it.
- `_1` is FNC1. The first one marks the symbol as GS1 data. There are no parentheses: the data is AI, value, AI, value.
- A variable-length AI that is not last gets another `_1` after its value. `Zpl.buildGs1DataMatrixData` adds it.
- An underscore inside a value is written as `__`.
- The printer chooses the symbol size. The renderer estimates it from the data length and picks the largest square that fits the item's box, up to 20 dots.

Designs saved with the old "QR code" item keep working: the server and the station both read the item as "2D barcode".

## What to check or fix

| # | Finding | Why it matters | What to do |
|---|---|---|---|
| 1 | A variable-length AI in the middle needs an FNC1 after it. Zebra's mode `D` example writes it as `>8`: `^FD(91)0005886>8(10)0000410549>8(99)05^FS`. The documentation does not say the printer adds it by itself. | Today only the lot is variable and it is last, so the barcode is correct. If the serial `(21)` is added before the lot, a scanner reads serial, "10" and lot as one long serial. | When a variable-length AI is not last, put `>8` after its value. `Zpl.sanitizeCode128` removes `>` from values, so the separator has to be added by the code that joins the segments. Keeping variable-length AIs at the end avoids the problem for one of them. |
| 2 | Done: the pallet barcode now ends with `(37)`, the box count. | The GS1 rules are understood to require `(37)`, the count of trade items, whenever `(02)` is used. The rule text was not found, so confirm it in the GS1 General Specifications. | Scan a pallet label to confirm. |
| 3 | The GTIN is not padded to 14 digits. | `(01)` and `(02)` are fixed at 14 digits. A 12 or 13 digit GTIN from the product data would give a wrong barcode and a wrong DataMatrix. | Left-pad with zeros to 14, or refuse to print. |
| 4 | Catch-weight GTIN. | GS1 is understood to expect a variable-measure item (one that carries `(3202)`) to use a GTIN-14 starting with 9. This is not confirmed. | Check the product GTINs with whoever owns the GS1 data. |
| 5 | A GS1-128 symbol holds at most 48 data characters. | The box data today is 16 for the GTIN, 10 for the weight and up to 22 for the lot. With a 20-character lot that is 48, exactly the limit. A date or a serial would not fit next to a long lot. | Count before adding AIs, or shorten the lot limit. Nothing checks the 48 today. When the bars do not fit the box even at 1 dot, the renderer prints them at 1 dot wider than the box, with no warning. |
| 6 | Which 2D symbol the receiving side expects. | The station prints GS1 DataMatrix because the production label has a DataMatrix variable. GS1 also defines a GS1 QR Code with the same data. | Scan a production label with the scanner set to send the symbology identifier: `]d2` is GS1 DataMatrix, `]Q3` is GS1 QR Code. |
| 7 | The DataMatrix size is an estimate. | The renderer counts digit pairs and single characters to guess the symbol size. If the printer picks a larger symbol, it prints wider than its box in the designer. | Print one label with a long lot and compare with the preview. |
| 8 | The DataMatrix has no text line. | The barcode prints its data as text under the bars. The DataMatrix does not. | Leave it unless someone needs to read the data by eye; the barcode text is the same data. |

## Do we need a library?

Not for printing. Sending data and letting the printer draw the code gives the sharpest bars, because the printer snaps them to its own dots, and the ZPL stays a few hundred bytes, which matters on a 9600 baud serial line.

Drawing the code in Java and sending it as a picture (`^GF`) is possible but worse: more code, a much larger print job, and bar widths that may not land on whole dots.

A library is only useful for the on-screen preview. Today the preview shows a striped box for the barcode and a dot pattern for the DataMatrix. That is enough to place the item, but it is not the real code. If the preview should show the real code:

| Option | Where it runs | Notes |
|---|---|---|
| bwip-js | Browser, JavaScript | Draws GS1-128 and GS1 DataMatrix from the same AI string. One script file in `module/static/`. |
| ZXing | Module, Java | Draws DataMatrix and Code 128. GS1 formatting is left to the caller. |
| Okapi Barcode | Module, Java | Draws GS1-128 and DataMatrix from an AI string. |
| Labelary | Web service | Turns ZPL into a picture. It sends label data to an outside server and does not work offline, so it does not suit the station. |

A Java library would be packed inside the module jar, as Thymeleaf and Jackson are. Licences and current versions were not checked.

## How to verify on a real printer

1. Print a box label and a pallet label.
2. Scan each barcode with a scanner or phone app that shows the AIs one by one. A plain scanner shows one long string, which does not prove the fields are split correctly.
3. Check that `(01)`, `(3202)` and `(10)` come back as three fields with the right values, and that `(00)` has 18 digits.
4. Scan the DataMatrix with the same app. It must show the same fields and values as the barcode.
5. If the labels go to a customer or warehouse, ask for their GS1 label requirements and have one label checked with a barcode verifier.

## Trying variations with Send test ZPL

The Support page has a **Send test ZPL** box that sends pasted ZPL to the printer, so a variation can be tried without a new release. The kernel adds the Move right and Move down shift (`^LS`, `^LT`) after `^XA` and changes nothing else. Each block below is one label. The GTIN and SSCC are made-up examples.

Serial before lot, with the `>8` separator (finding 1). The scan should show `(21)` as `12345` and `(10)` as `LOT1`:

```
^XA^FO50,50^BY2,3,100^BCN,100,N,N,N,D^FD(01)90012345678908(21)12345>8(10)LOT1^FS^XZ
```

The same without `>8`. If the scan shows one serial `1234510LOT1`, the printer does not add the separator by itself:

```
^XA^FO50,50^BY2,3,100^BCN,100,N,N,N,D^FD(01)90012345678908(21)12345(10)LOT1^FS^XZ
```

Pallet with the item count `(37)` (finding 2):

```
^XA^FO50,50^BY2,3,100^BCN,100,N,N,N,D^FD(00)000423600010000013(02)90012345678908(37)56^FS^XZ
```

GS1 DataMatrix with the same data as the box barcode. This is what the station prints:

```
^XA^FO50,50^BXN,6,200,,,,_^FD_10190012345678908320200274110LOT1^FS^XZ
```

Serial before lot in a DataMatrix, with `_1` after the serial:

```
^XA^FO50,50^BXN,6,200,,,,_^FD_101900123456789082112345_110LOT1^FS^XZ
```

If the scan shows `_1` as text, the printer did not take `_` as the escape character. Try the same label with `~` in both places (`,,,,~^FD~101...`).

## Sources

- Zebra, `^BC` Code 128: <https://docs.zebra.com/us/en/printers/software/zpl-pg/c-zpl-zpl-commands/r-zpl-bc.html>
- Zebra, `^BX` Data Matrix: <https://docs.zebra.com/us/en/printers/software/zpl-pg/c-zpl-zpl-commands/r-zpl-bx.html>
- GS1 General Specifications: <https://ref.gs1.org/standards/genspecs>
- GS1 New Zealand, GS1-128 specifications: <https://support.gs1nz.org/hc/en-us/articles/360039815211-GS1-128-Barcode-Specifications>
- GS1, FNC1 change notice: <https://www.gs1.org/docs/barcodes/GSCN_16_477_FNC1.pdf>
- TEC-IT, GS1 application identifiers: <https://www.tec-it.com/en/support/knowbase/gs1-application-identifier/Default.aspx>

The Zebra pages were read through an automatic summary, because the page text came back as navigation only. Check the exact wording on the live pages before quoting them.
