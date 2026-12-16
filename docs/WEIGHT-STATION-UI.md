# Weight station mockup on the PoC stack

This document answers one question: can the weight station mockup be built in `poc-live-v2` with the libraries the PoC already uses, and stay easy to use on a touchscreen?

Yes. The mockup uses no library at all, and nothing in it needs one. The work is moving its logic from browser JavaScript into Java handlers and SQLite. A few points are not about libraries and need a decision first. They are listed under [Decisions needed](#decisions-needed).

No code was changed for this review.

## What was reviewed

- The mockup: `~/Downloads/weight-station-mockup.html`. It is byte-for-byte the same file as `labeling/docs/mockups/weight-station/weight-station-mockup.html`, which is built from the split pages in that folder (`login.html`, `index.html`, `weight.html`, `products.html`, `setup.html`, `label-designs.html`, `assets/`). The split pages were read, not the bundle.
- The PoC: `station-module` (templates, page classes, migrations), `station-module-api`, and the kernel's router, static file handling, module scanner and browser launcher.
- Public documentation for htmx 2, the HTML `<dialog>` element, CSS `touch-action`, Edge kiosk mode, and touch target sizes. Links are at the end.

The mockup was not run on a station touchscreen. Sizes in millimetres below are calculated, not measured.

## What each side is made of

| | Mockup | PoC station |
|---|---|---|
| Markup | Plain HTML, built by JavaScript template strings | Thymeleaf 3.1.3 templates inside the module jar |
| Style | Two plain CSS files (`app.css`, `mockup.css`), CSS variables, grid and flex | Plain CSS (`kernel.css` plus a `<style>` block in `layout.html`) |
| Behaviour | Vanilla JavaScript, about 600 lines over all pages | htmx 2.0.4 plus two small scripts |
| State | `localStorage` in the browser | SQLite (`m_*` tables) and synced tables |
| Icons, logo | Inline SVG, one SVG logo file | None yet |
| Fonts | Three `woff2` files | System fonts |
| Frameworks, build step | None | None |

The mockup's look comes only from CSS. That CSS can move into the module almost unchanged, served from `module/static/` at `/static/module/...`. The module has no `static` folder today, but the kernel route for it exists (`Router.moduleStatic`) and it accepts sub-folders.

## How each mockup part maps

No row below needs a new library.

| Mockup part | How to build it on the PoC |
|---|---|
| Header, top bar, footer, device chips | Thymeleaf fragments in `layout.html`. The clock stays a few lines of JavaScript. Internet state already comes from `/support/status.json`. |
| Three-column weight page | One Thymeleaf template with the mockup's grid CSS |
| Scale panel: status bar, net weight, gauge, gross | An htmx polled fragment, as `/fragments/weight` works today. The gauge positions are percentages; Java computes them and writes them as inline styles. |
| Modals (date, lot, tare, establishment, product, cases, delete, end pallet) | `hx-get="/modal/..."` swaps the modal fragment into an empty `#modalRoot`. The mockup's `.scrim` and `.modal` CSS is reused. Closing empties the root. The native `<dialog>` element is an alternative: with `showModal()` the browser makes the rest of the page inert. |
| Number keypad | Stays in the browser, about 10 lines (`wirePad` in the mockup). A key press should not go to the server. |
| Calendar | Server renders one month as a fragment. Previous and next are `hx-get` buttons. |
| Product search | `hx-get` with `hx-trigger="input changed delay:200ms"` returns the filtered list. |
| Toast messages | The handler adds an `HX-Trigger` response header and a few lines of JavaScript show it. `Response` already carries headers. |
| Pallet panel, case count, totals | A fragment re-rendered after each print or delete, sent with the response as an out-of-band swap (`hx-swap-oob`). |
| Cases table, delete one, delete all, confirmations | Forms with `hx-post`, as Print and Close pallet work today |
| "Simulate scale" button | The dev kernel already has a simulated scale and printer with its own page. The button belongs to dev mode only. |
| Sign-in with ID and PIN | The page is easy. The PoC has no users at all, so this is a feature, not a UI task. |
| Setup tiles and device cards | Setup is a kernel page. Restyling it means a new `station-kernel.jar`, not a module release. |
| Label designs page | The PoC has its own Labels page. The mockup version is a simplified picture of the designer and is out of scope here. |

The htmx features named above (`every` polling, `hx-swap-oob`, `hx-on`, `HX-Trigger`) are all in htmx 2 core. Morphing swaps and server-sent events are extensions and are not needed.

## What changes in how it works

In the mockup, JavaScript holds everything: the product, the cases, the pallet number, the overrides. It redraws the page from that state and saves it to `localStorage`.

On the PoC, the same state lives in the station database and Java decides what the page shows. The browser asks for HTML pieces and puts them in place. This is already how Print, the label list and the pallet panel work. A power cut, a browser restart or a module update then does not lose the pallet.

Three things should stay in the browser because a server round trip adds nothing: the keypad, the clock, and opening and closing a modal.

## Gaps found in the PoC

These are small, and each has a way around it.

**Font files get the wrong content type.** The kernel picks the type with `URLConnection.guessContentTypeFromName`. On Java 25 this returns `image/svg+xml` for `.svg` and nothing for `.woff2`, so fonts would go out as `application/octet-stream`. Edge and Chrome may still load them; this was not tested. Two ways to be safe: embed the fonts in the CSS as data URLs (the single-file mockup already does this), which needs no kernel change, or add `woff2` to `Router.contentType`, which needs a new kernel jar.

**No streaming responses.** A module handler returns a whole `Response` with a byte array. Server-sent events and WebSockets are not possible without changing the kernel and `station-module-api`. Polling a local address is enough for a scale readout, so this does not block anything.

**The module cannot start threads.** The scanner rejects a module that starts a thread. See the first decision below.

**Polling must not replace buttons.** `print.html` already carries this lesson: a button swapped between press and release loses the tap. The polled area must hold only read-only content (status bar, weights, gauge). Buttons and modals stay outside it.

**Poll rate.** The weight fragment polls every 1 s today. The mockup's "settling, accepted" feedback needs something nearer 300 to 500 ms. The htmx documentation shows `every 2s` and has no millisecond example. If `every 500ms` does not work, a five-line `fetch` loop does the same job.

## Decisions needed

1. **Who prints the label when the weight is stable?** In the mockup a case on the scale is accepted and labelled with no tap. In the PoC the operator presses Print, and the module cannot run a background loop.
   - Option A: the poll request does it. When the polled handler sees a stable weight in range, it prints, stores the case and returns the "accepted" state. It must print once per case: after a print it waits for the weight to fall below the ignore limit (1.00 lb in the mockup) before it can print again, and the check must be synchronized. Printing stops if the browser is closed, which is acceptable because the operator works on that screen. Module only.
   - Option B: the kernel calls the module on each scale reading. This does not depend on the browser, but it changes `station-module-api` and the kernel.
   - Recommendation: A for the PoC.
2. **Where does the weight range come from?** The mockup shows a minimum and maximum net weight per product. The module's `Product` record has `shelfLifeDays`, `casePerPallet`, `boxTare` and `target`, but no minimum or maximum.
3. **Settle rule.** The mockup's Setup has "stable after 3 readings within 0.02 lb" and "ignore below 1.00 lb". The kernel passes on the scale's own stable flag. Either that flag is enough, or the module applies the mockup's rule over the polled readings.
4. **Delete a case, delete all cases.** `m_box` has no delete today. It needs a rule for what the server is told about a deleted case.
5. **New data the pages need.** Establishment list, production date, lot override, sell-by override, tare override, pallet tare, operator. These are new `m_*` columns or synced tables.
6. **Sign-in.** Where employee IDs and PINs come from, and whether the station can check them offline.
7. **Setup page.** Keep the kernel's plain Setup page, or restyle it to match (kernel change).

## Touchscreen review of the mockup

### What it already does well

- One minimum size for everything tappable: `--touch: 64px`, with 88 px tiles and 58 px inputs.
- `touch-action: manipulation` on every element, which turns off double-tap zoom so taps are not delayed.
- Every button gives feedback on press (`:active` scale). Hover effects are limited to devices that hover (`@media (hover:hover)`).
- Text selection is off for the shell and on for inputs. `overscroll-behavior: contain` stops a scroll from dragging the page behind a modal.
- An on-screen keypad for lot, tare, station number, pallet number and sign-in, so the Windows keyboard is not needed for those.
- State is shown with words and colour together ("REJECTED · UNDER BY 0.42 LB"), and numbers use tabular figures so they do not jump.
- A visible focus ring and reduced-motion support.

### What to change to keep it touch-friendly

| Finding | Why it matters | Suggested change |
|---|---|---|
| 64 CSS px is about 17 mm at 96 px per inch | A study summarised by the W3C found accuracy stopped improving at about 20 mm. Vendor guidance for gloved hands ranges from 19 to 25 mm. The real size depends on the monitor and Windows scaling. | Measure on the station screen. Raising `--touch` to about 76 px is a one-line change. |
| Text of 11 to 13 px (chips, hints, gauge labels, footer) | Hard to read at arm's length | 14 px minimum, 16 px for anything the operator must read to act |
| Tapping outside a modal closes it | A stray touch throws away a typed value | Close only with the X or Cancel on modals that have inputs |
| Manual weight and pallet tare have no keypad | The operator needs the Windows touch keyboard | Use the same keypad as lot and tare |
| Product search needs letters | Same | Search by code with the keypad and show the list; keep the text field for a real keyboard |
| Operator is a native `<select>` | Native dropdown rows are small and look different per browser | A list of large buttons, as the establishment picker does |
| Lists scroll inside a modal that also scrolls | Nested scrolling is hard to control by touch | Give the list the modal's remaining height and let only the list scroll |
| Validation errors appear only as a 2.6 s toast | Easy to miss | Show the error next to the field and keep it until fixed |
| Pinch zoom still works | `manipulation` keeps pinch zoom on. An accidental pinch leaves the page zoomed. | `touch-action: pan-x pan-y` on the page |
| The browser opens as a normal window | Address bar, tabs and browser gestures are reachable | See below |

### Browser window

`BrowserOpener` starts Edge or Chrome with the URL only. Microsoft documents a kiosk launch for Edge 87 and later: `msedge.exe --kiosk <url> --edge-kiosk-type=fullscreen`. That is a kernel change. A command-line kiosk does not lock Windows itself; Microsoft staff recommend assigned access for that, which is an IT setting.

### Not checked

- How the three columns fit on the real station screen. Under 1000 px wide the page becomes one column and scrolls. The station's resolution is not known here.
- Font loading with the current content type.
- Glove type. Some gloves do not register on capacitive screens, whatever the button size.

## Where the work lands

| Piece | Module release (hot update) | New kernel jar |
|---|---|---|
| Templates, CSS, fonts as data URLs, logo, keypad script | Yes | |
| Weight page handlers, modals, pallet and case actions | Yes | |
| New `m_*` tables and columns (migrations) | Yes | |
| Auto-print through the poll (option A) | Yes | |
| `woff2` content type, kiosk launch, Setup restyle | | Yes |
| Scale events pushed to the module (option B), streaming | | Yes, plus `station-module-api` |

A first version that covers the weight page with option A needs no kernel change.

## Sources

- htmx 2 documentation: <https://v2.htmx.org/docs/>
- htmx 2 SSE extension: <https://v2.htmx.org/extensions/sse/>
- MDN, the `<dialog>` element: <https://developer.mozilla.org/en-US/docs/Web/HTML/Element/dialog>
- MDN, `touch-action`: <https://developer.mozilla.org/en-US/docs/Web/CSS/touch-action>
- W3C, summary of research on touch target size: <https://www.w3.org/WAI/GL/mobile-a11y-tf/wiki/Summary_of_Research_on_Touch/Pointer_Target_Size>
- Microsoft, Edge kiosk mode: <https://learn.microsoft.com/deployedge/microsoft-edge-configure-kiosk-mode>
- Vendor article on gloved touch targets: <https://www.cdtech-display.com/knowledges/how-to-optimize-ui-button-size-for-gloved-users-in-industrial-hmis/>
