# Images on labels

A label design can carry up to 4 black-and-white pictures, such as a USDA inspection mark. The picture is uploaded in the label designer, placed like any other item, synced to the stations with the label, and printed by the Zebra as a graphic.

## Adding an image

1. Open a label in the designer on the server (`/admin/labels`).
2. Under **Images**, click **Add image** and choose a PNG, JPEG, GIF or BMP file.
3. The image appears on the layout at the top left. Drag it into place and set **Width (%)**. The height follows the picture's shape.
4. Save. Stations get the label, with the image inside it, on their next sync.

**Remove** in the Images table takes the image off the label and out of the design.

`docs/usda/` has two starter files, `usda-meat.png` and `usda-poultry.png`. They were cropped from a small screenshot and enlarged, so the edges are soft. Use the official artwork for production labels.

## What makes a good file

- Black artwork on a white or transparent background. The browser turns every dot into black or white: anything darker than mid-grey prints black. Grey shading and colour do not survive.
- One mark per file, upright, cropped close to the artwork.
- 300 to 600 pixels on the longer side. Larger files are scaled down to 600. A file smaller than its printed size is enlarged and prints with stepped edges. Each station prints at its printer's resolution: 300 pixels cover one inch at 300 dpi, and 203 pixels at 203 dpi.

## How it works

The designer converts the file in the browser to one bit per dot and stores it in the label as `images`: an id (`IM1`), a name, width, height and the dots as base64. No picture file is kept on the server and the station needs no image library.

The layout item's field is `image:IM1`. When a label prints, the station module's `LabelRenderer` scales the dots to the item's width and `LabelGraphic` writes them as a `^GFA` graphic field:

```
^FO60,45^GFA,8712,8712,33,<compressed dots>^FS
```

The dots are compressed with ZPL's run-length letters, where `:` repeats the row above and `,` or `!` fills the rest of a row. A ring 264 dots wide (0.88 in at 300 dpi) that takes 8,712 bytes raw went out as about 2,400 characters.

The station's label preview shows the same picture.

## What to check on the printer

Nothing here was printed yet.

- **Print time on a serial cable.** Every label carries the whole picture. At 9600 baud the printer receives about 960 characters a second, so the ring above adds about 2.5 seconds. A mark with small text compresses less. If labels get slow, make the image narrower, raise the baud rate, or use the network port.
- **Small text.** The lettering inside a USDA mark is small. Print the mark at its real size and read it. If letters fill in, start from a larger, cleaner file.
- **Compression.** The run-length format was written from the ZPL documentation as I remember it and checked by decoding it back, but not on a printer. A garbled or shifted picture points here.
- **Size rules.** USDA sets minimum sizes and exact wording for the inspection legend. Confirm the printed size with whoever owns label approval.
