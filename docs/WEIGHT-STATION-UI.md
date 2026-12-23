# Weight station mockup on the station stack

This document answers one question: can the weight station mockup be built with the libraries the station already uses, and stay easy to use on a touchscreen?

Yes. The mockup uses no library at all, and nothing in it needs one. The work is moving its logic from browser JavaScript into Java handlers and SQLite. A few points are not about libraries and need a decision first. They are listed under [Decisions needed](#decisions-needed).

No code was changed for this review.

## What was reviewed

- The mockup in `labeling/docs/mockups/weight-station` (outside this repository), as it was on 2026-12-22. The split pages were read (`index.html`, `weight.html`, `products.html`, `transactions.html`, `setup.html`, `support.html`, `assets/`), not the bundle built from them, `weight-station-mockup.html`.
- The station code: `station-module` (templates, page classes, migrations), `station-module-api`, and the kernel's router, static file handling, module scanner and browser launcher.
- Public documentation for htmx 2, the HTML `<dialog>` element, CSS `touch-action`, Edge kiosk mode, and touch target sizes. Links are at the end.

The mockup was not run on a station touchscreen. Sizes in millimetres below are calculated, not measured.

## What each side is made of

| | Mockup | Current station |
|---|---|---|
| Markup | Plain HTML, built by JavaScript template strings | Thymeleaf 3.1.3 templates inside the module jar |
| Style | Two plain CSS files (`app.css`, `mockup.css`), CSS variables, grid and flex | Plain CSS (`kernel.css` plus a `<style>` block in `layout.html`) |
| Behaviour | Vanilla JavaScript, about 1,100 lines over all pages | htmx 2.0.4 plus two small scripts |
| State | `localStorage` in the browser | SQLite (`m_*` tables) and synced tables |
| Icons, logo | Inline SVG, one SVG logo file | None yet |
| Fonts | Three `woff2` files | System fonts |
| Frameworks, build step | None | None |

The mockup's look comes only from CSS. That CSS can move into the module almost unchanged, served from `module/static/` at `/static/module/...`. The module has no `static` folder today, but the kernel route for it exists (`Router.moduleStatic`) and it accepts sub-folders.

## How each mockup part maps

No row below needs a new library.

| Mockup part | How to build it on the station |
|---|---|
| Header, top bar, footer, device chips | Thymeleaf fragments in `layout.html`. The clock stays a few lines of JavaScript. Internet state already comes from `/support/status.json`. |
| Three-column weight page | One Thymeleaf template with the mockup's grid CSS |
| Scale panel: status bar, net weight, gauge, gross | An htmx polled fragment, as `/fragments/weight` works today. The gauge positions are percentages; Java computes them and writes them as inline styles. |
| Modals (date, lot, tare, establishment, product, cases, delete, end pallet) | `hx-get="/modal/..."` swaps the modal fragment into an empty `#modalRoot`. The mockup's `.scrim` and `.modal` CSS is reused. Closing empties the root. The native `<dialog>` element is an alternative: with `showModal()` the browser makes the rest of the page inert. |
| On-screen keyboard | Stays in the browser, about 100 lines in the mockup's `shell.js`. A key press should not go to the server. |
| Calendar | Server renders one month as a fragment. Previous and next are `hx-get` buttons. |
| Product search | `hx-get` from the Search button returns one page of the filtered list. Previous and next are `hx-get` buttons too. |
| OK dialogs and error messages | The handler returns the dialog as a fragment, or adds an `HX-Trigger` response header that a few lines of JavaScript show. `Response` already carries headers. |
| Pallet panel, case count, totals | A fragment re-rendered after each print or delete, sent with the response as an out-of-band swap (`hx-swap-oob`). |
| Cases table, delete one, delete all, confirmations | Forms with `hx-post`, as Print and Close pallet work today |
| Reprint from the cases list | An `hx-post` with the box serial. The handler prints the same label again with the same serial and adds no box. See the gap below. |
| "Demo" buttons | The dev kernel already has a simulated scale and printer with its own page. The buttons belong to dev mode only. |
| Transactions page | A module page over the station's own `m_*` tables. Upload state is in `kernel_outbox`, which the module cannot read: `Outbox` gives it only the number waiting. |
| Admin password on Setup, with a reset code | Setup is a kernel page, so the password, its hash and the reset code need a new `station-kernel.jar`. The reset code also needs a page on the server. Decided on 2026-12-22, not built. |
| Entra ID fields and pairing on Setup | Kernel and server work, not a UI task. Not built. |
| Support page | A kernel page as well. The mockup's scale test has nothing behind it in the kernel. |
| Setup tiles and device cards | Setup is a kernel page. Restyling it means a new `station-kernel.jar`, not a module release. |

The htmx features named above (`every` polling, `hx-swap-oob`, `hx-on`, `HX-Trigger`) are all in htmx 2 core. Morphing swaps and server-sent events are extensions and are not needed.

## What changes in how it works

In the mockup, JavaScript holds everything: the product, the cases, the pallet number, the overrides. It redraws the page from that state and saves it to `localStorage`.

On the station, the same state lives in the station database and Java decides what the page shows. The browser asks for HTML pieces and puts them in place. This is already how Print, the label list and the pallet panel work. A power cut, a browser restart or a module update then does not lose the pallet.

Three things should stay in the browser because a server round trip adds nothing: the keyboard, the clock, and opening and closing a modal.

## Gaps found in the current station

These are small, and each has a way around it.

**Font files get the wrong content type.** The kernel picks the type with `URLConnection.guessContentTypeFromName`. On Java 25 this returns `image/svg+xml` for `.svg` and nothing for `.woff2`, so fonts would go out as `application/octet-stream`. Edge and Chrome may still load them; this was not tested. Two ways to be safe: embed the fonts in the CSS as data URLs (the single-file mockup already does this), which needs no kernel change, or add `woff2` to `Router.contentType`, which needs a new kernel jar.

**Reprint is not built.** Decided: the operator can reprint a label only while its pallet is open. The station has no list of the open pallet's labels with a reprint button. `m_box` keeps the serial, label id, net weight and time, but not the custom field values or the ZPL. A reprint built from that could differ from the first label if the product or the label design has changed since. Store the ZPL that was sent with each box, in a new `m_*` column, and send it again. This is a module release.

**A page error shows nothing.** When the printer fails, the page tells the operator to press Print again. With automatic printing there is no such button, so use the mockup's dialog: it says the label did not print and offers **Retry**, and the case joins the pallet only when its label has printed. When the page's own code fails, the kernel answers 500 and htmx leaves the page as it was. The operator must see a message in both cases, on Print and on reprint. A few lines of JavaScript on the `htmx:responseError` event (and `htmx:sendError`, for no answer at all) can open the mockup's dialog. This is a module release too.

**No streaming responses.** A module handler returns a whole `Response` with a byte array. Server-sent events and WebSockets are not possible without changing the kernel and `station-module-api`. Polling a local address is enough for a scale readout, so this does not block anything.

**The module cannot start threads.** The scanner rejects a module that starts a thread. See the first decision below.

**Polling must not replace buttons.** `print.html` already carries this lesson: a button swapped between press and release loses the tap. The polled area must hold only read-only content (status bar, weights, gauge). Buttons and modals stay outside it.

**Poll rate.** The weight fragment polls every 1 s today. The mockup's "settling, accepted" feedback needs something nearer 300 to 500 ms. The htmx documentation shows `every 2s` and has no millisecond example. If `every 500ms` does not work, a five-line `fetch` loop does the same job.

## Decisions needed

1. **How is the automatic print triggered?** Decided: a box label always prints by itself when the weight is stable, following the settings on Setup. There is no Print button. The mockup has two settings for it, under Scale: "Stable after (readings)", 3 by default, and "New weighing at (% change)", 10 by default. Not built: today the operator presses Print, and the module cannot run a background loop. Two ways to trigger it:
   - Option A: the poll request does it. When the polled handler sees a stable weight in range, it prints, stores the case and returns the "accepted" state. It must print once per case: after a print it waits for the weight to fall below 1 lb, or to change by the "new weighing" percentage, before it can print again, and the check must be synchronized. Printing stops if the browser is closed, which is acceptable because the operator works on that screen. Module only.
   - Option B: the kernel calls the module on each scale reading. This does not depend on the browser, but it changes `station-module-api` and the kernel.
   - Recommendation: A.
2. **Where does the weight range come from?** The mockup has a target and an allowed deviation below and above it per product. The module's `Product` record has `target` but no deviations.
3. **Settle rule.** The mockup's Setup has "Stable after (readings)", 3 by default. It does not say how close the readings must be. The kernel has no settle rule: it marks every line it can read as pounds as stable (see [SCALE.md](SCALE.md)). So the module, or the kernel, has to apply a rule such as the mockup's over the readings.
4. **Delete a case, delete all cases.** `m_box` has no delete today. It needs a rule for what the server is told about a deleted case.
5. **New data the pages need.** Establishment list, production date, lot override, label date override, tare override, pallet tare. These are new `m_*` columns or synced tables.
6. **Admin password outside Setup.** Decided: it also covers changing the establishment, the box tare and the pallet tare, as in the mockup. Those pages belong to the module and the password belongs to the kernel, which hides its tables from the module. The kernel therefore has to offer the check through `station-module-api`, and every station needs that kernel before a module can use it.
7. **Setup page.** Keep the kernel's plain Setup page, or restyle it to match (kernel change).

## Touchscreen review of the mockup

### What it already does well

- One minimum size for everything tappable: `--touch: 64px`, with 88 px tiles and 58 px inputs.
- `touch-action: manipulation` on every element, which turns off double-tap zoom so taps are not delayed.
- Every button gives feedback on press (`:active` scale). Hover effects are limited to devices that hover (`@media (hover:hover)`).
- Text selection is off for the shell and on for inputs. `overscroll-behavior: contain` stops a scroll from dragging the page behind a modal.
- An on-screen keyboard for every text and number field, so the Windows touch keyboard is not needed.
- Long lists are paged with Previous and Next instead of scrolled.
- Errors and results open as a dialog that stays until OK is tapped.
- State is shown with words and colour together ("REJECTED · UNDER BY 0.42 LB"), and numbers use tabular figures so they do not jump.
- A visible focus ring and reduced-motion support.

### What to change to keep it touch-friendly

| Finding | Why it matters | Suggested change |
|---|---|---|
| 64 CSS px is about 17 mm at 96 px per inch | A study summarised by the W3C found accuracy stopped improving at about 20 mm. Vendor guidance for gloved hands ranges from 19 to 25 mm. The real size depends on the monitor and Windows scaling. | Measure on the station screen. Raising `--touch` to about 76 px is a one-line change. |
| Text of 11 to 13 px (chips, footer, some notes) | Hard to read at arm's length | 14 px minimum, 16 px for anything the operator must read to act |
| Tapping outside a modal closes it | A stray touch throws away a typed value | Close only with the X or Cancel on modals that have inputs |
| Setup uses native `<select>` lists | Native dropdown rows are small and look different per browser | A list of large buttons, as the establishment picker does |
| Pinch zoom still works | `manipulation` keeps pinch zoom on. An accidental pinch leaves the page zoomed. | `touch-action: pan-x pan-y` on the page |
| The kernel opens the browser as a normal window | Address bar, tabs and browser gestures are reachable | See below |

### Browser window

`BrowserOpener` starts Edge or Chrome with the URL only. Microsoft documents a kiosk launch for Edge 87 and later: `msedge.exe --kiosk <url> --edge-kiosk-type=fullscreen`. With the kernel started as a service with `--no-browser`, a shortcut in the Startup folder does this with no kernel change; see [OFFLINE-CLIENT-SETUP.md](OFFLINE-CLIENT-SETUP.md). Doing it from `BrowserOpener` is a kernel change. A command-line kiosk does not lock Windows itself; Microsoft staff recommend assigned access for that, which is an IT setting.

### Not checked

- How the three columns fit on the real station screen. The station screens are 1280 × 1024 touchscreens, and pages must fit with no scrolling, so long lists (products, cases) have to be paged. The mockup is written for that size and pages its lists, but this review did not measure it at 1024 px high.
- Font loading with the current content type.
- Glove type. Some gloves do not register on capacitive screens, whatever the button size.

## Where the work lands

| Piece | Module release (hot update) | New kernel jar |
|---|---|---|
| Templates, CSS, fonts as data URLs, logo, keyboard script | Yes | |
| Weight page handlers, modals, pallet and case actions | Yes | |
| New `m_*` tables and columns (migrations) | Yes | |
| Auto-print through the poll (option A) | Yes | |
| `woff2` content type, kiosk launch by the kernel, Setup and Support restyle, admin password | | Yes, plus `station-module-api` for the tare and establishment check |
| Scale events pushed to the module (option B), streaming | | Yes, plus `station-module-api` |

A first version of the weight page with option A needs no kernel change, as long as changing the tare and the establishment waits for the kernel that has the password check.

## Sources

- htmx 2 documentation: <https://v2.htmx.org/docs/>
- htmx 2 SSE extension: <https://v2.htmx.org/extensions/sse/>
- MDN, the `<dialog>` element: <https://developer.mozilla.org/en-US/docs/Web/HTML/Element/dialog>
- MDN, `touch-action`: <https://developer.mozilla.org/en-US/docs/Web/CSS/touch-action>
- W3C, summary of research on touch target size: <https://www.w3.org/WAI/GL/mobile-a11y-tf/wiki/Summary_of_Research_on_Touch/Pointer_Target_Size>
- Microsoft, Edge kiosk mode: <https://learn.microsoft.com/deployedge/microsoft-edge-configure-kiosk-mode>
- Vendor article on gloved touch targets: <https://www.cdtech-display.com/knowledges/how-to-optimize-ui-button-size-for-gloved-users-in-industrial-hmis/>
