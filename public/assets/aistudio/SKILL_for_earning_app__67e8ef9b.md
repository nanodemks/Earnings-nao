---
name: earning-android
description: Rules for PD's "earning" native Android app (az.pdr.earning). Use for any planning, design, code or review work on earning or the old earnings app.
---

# earning: project rules

Condensed from the skill files PD supplied (mobile-app-ui-design, better-*, Emil Kowalski's set). Most were written for the web; the Android values below are a translation. Where the project's code or PD says otherwise, they win.

## Project
- Native Android rewrite of the Capacitor app `com.pd.earnings` ("العمل"). New name **earning**, package **az.pdr.earning**. Arabic, RTL, offline. Target Android 16+, arm64.
- Improve part by part, do not port as is. Keep the old app installed until totals match.
- Data moves through the old app's backup JSON: `app:"earnings"`, `version:5`; optional envelope `enc:1` (AES-256-GCM, PBKDF2-SHA256, fields iter/salt/iv/data). Not in the file: PIN, biometric, Wi-Fi settings, custom font, Dropbox link.
- Before writing import code, read the old app's `norm()` and `payload()` from the repo zip. After import, show counts and totals to compare.
- Code is not in this skill: ask for the repo zip when needed.

## How to work with PD
- Reply in short Arabic: what changed, what was verified, what was not.
- New feature or visual change: propose (with preview if possible), build only after approval. Keep the app simple.
- He works from a phone via the GitHub website. Give complete changed files only, marked replace or new. No terminal commands. Build runs on GitHub Actions; he cannot download XML files (deliver XML such as workflows as an HTML page with a copy button).
- Run the fewest checks that relate to the change. Never claim a screen was seen if it was not rendered.

## Each part, in this order
1. What is the person doing here, and what must they notice first?
2. List every state: empty, one, many, running shift, error, locked.
3. Propose, preview, wait.
4. Build, then break it (below).

## Layout
- One primary action per screen, within thumb reach. The key number is never buried.
- Group with space first, background second, lines last. Gap between groups at least 2x the gap inside.
- Spacing steps 4/8/12/16/24. Screen margin about 16dp. One set of alignment edges.
- Use start/end, never left/right. Respect system bar and keyboard insets (edge to edge).
- Nothing clipped at 320dp width or large font: min height, not fixed height; let rows wrap.
- Hidden content needs a visible cue (chevron, peek).

## Type and Arabic
- One family, about 4 sizes and 2–3 weights, in sp, named by role.
- Never add letter spacing to Arabic. Give Arabic enough line height.
- Tabular figures for money, timers and columns. Never truncate amounts, dates or anything compared.
- Isolate mixed-direction runs (amounts with DH, device names, times). Digits keep their order.

## Colour
- One neutral ramp, one accent, only the status colours actually used. Components use role names (surface, text, textSecondary, accent, danger), never raw hex.
- Contrast: text 4.5:1, large text and component edges 3:1. Measure in light and dark; compute, never guess.
- Meaning never by colour alone (credit: minus sign and label).
- One filled accent button per screen.

## Surfaces and icons
- Nested radius: outer = inner + padding.
- One icon set, outline by default, filled when selected. Mirror only direction icons in RTL (back, chevrons), not clocks or logos.
- Avoid glow, glass and decorative gradients.

## Accessibility
- Touch target at least 48x48dp, never overlapping.
- Every icon button has a contentDescription naming the action.
- Every swipe or drag has a tap alternative.
- Toasts with an action (undo) or an error must not vanish too fast to use.
- Visible field labels; placeholder is not a label. Money fields use the decimal keyboard. Accept input, then validate; errors sit beside the field and say how to fix.

## Motion
- First ask how often it is seen. Tens of times a day: none or barely visible. Occasional (sheet, dialog, toast): standard. Rare (payment received): a little delight.
- Name the purpose (feedback, origin, state, avoiding a jump) or drop it.
- Ease out, never ease in. Press 100–160ms, menu 150–250ms, sheet 200–450ms; exit shorter than enter. No scale from 0.
- Bounce only after a drag or fling. Gestures follow the finger 1:1, are interruptible, dismiss on distance or velocity.
- Honour the system animation scale: at zero, no movement.

## Writing
- One word per thing everywhere (reuse the old app's terms: كريدي، عن بعد، استلمت الدفعة).
- Buttons start with a verb and name the object; no "نعم/موافق".
- Undo for frequent reversible actions (delete to trash). Confirm when data is replaced or lost, and say what and how much.
- Empty screens say what goes there and offer the next action.

## Break it
Try: zero, one, 1000+ records; 0, negative and 100000+ amounts; long Arabic notes; long Latin device names inside Arabic; missing optional fields; shift crossing midnight or a clock change; 200% font; 320dp; dark mode; rotation and process death mid-shift.

## Review report
Rank by user impact: HIGH (blocks, misleads, hides, loses data), MEDIUM, LOW. At most 15 findings, each with file:line, current behaviour and fix. Prefer in order: delete, use the platform control, reuse, correct a value, add. Unrun checks are "not verified".
