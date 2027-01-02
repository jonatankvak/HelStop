# Pass 7: UI/UX & Design System Review

Applies to **both**:
1. **New or edited designs** (Penpot boards/components and `DESIGN.md`) — run before presenting designs as ready or starting implementation.
2. **Implemented UI** (`:core:designsystem`, `:core:maps`, `:feature:*` Composables, `:app` UI in `strip/` and `navigation/`).

Every finding must cite concrete visual evidence (rendered PNG / screenshot) or structural evidence (Penpot node / `file:line`), rated by **NN/g mobile usability severity** (`0` preference — drop; `1` cosmetic — Nit; `2` minor friction — Should Fix; `3–4` major/blocking usability or contract defect — Must Fix).

---

## 1. Mandatory Dual-Mode Inspection

Never review UI or Penpot work from code or JSON alone, and never rely on vision alone for exact tokens or variants.

### A. Visual inspection (rendered pixels)
- **Penpot designs**: Export every created/modified screen board via `export_shape` (PNG) and inspect the rendered image at full resolution (whole showcase + individual screens where detail is dense).
- **Compose UI**: Inspect rendered `@Preview` PNGs (`android preview render` via `compose-preview`) and/or Before/After device screenshots from `/push` Step 3, comparing against the authoritative Penpot page (`AGENTS.md`).

### B. Structural audit (deterministic checks)
- **Penpot** (via `penpot_get_page_tree` or read-only `execute_code`):
  - Flag text nodes whose trimmed characters are icon substitutes (`^[⌃^v<>×x◎○●•+−–—→←↑↓]$` or single symbol glyphs) where a vector icon or library component belongs.
  - Verify library component variants match the screen context (for example, `Bottom Bar` `Active` variant matches the screen's tab).
  - Verify containment (`penpotUtils.isContainedIn`) so labels, badges, and buttons stay inside their parent frame without unintended clipping.
  - Check fills, strokes, and typography against `DESIGN.md` tokens (`Space Grotesk` display/metrics, `Plus Jakarta Sans` body, exact palette).
- **Compose**:
  - Flag Unicode symbol strings inside `Text(...)` acting as icons/buttons instead of `Icon(HelStopIcons.*)` or vector resources.
  - Verify canonical `:core:designsystem` primitives (`HelStopPrimaryButton`, `HelStopXpPill`, `HelStopRouteBadge`, `HelStopListRow`, `HelStopIcons`) are reused rather than hand-rolled lookalikes.
  - Verify large-text (`fontScale > 1.3f`) reflow and `@Preview` coverage for changed screens.

---

## 2. HelStop Design System Fidelity (`DESIGN.md`)

- **Color & ink pairing**: Bright fills (`modeMetro`, `modeFerry`, `reward`) pair with dark ink (`#14191F`); deep fills (`modeTram`, `modeBus`, `modeRail`, `live`, `action`) pair with white ink (`#FFFFFF`); text on `canvas`/`surface`/`*Soft` uses `*OnSoft` tokens.
- **Surface grammar**:
  - Floating map HUDs, chips, and tactile buttons use `1.5dp` `borderStrong` (`#14191F`).
  - `3dp` tactile bottom lip belongs only on primary CTAs and key tactile chips.
  - Secondary buttons use `surface` (`#FFFFFF`) fill, `1.5dp` ink outline, and no bottom lip.
  - Inside sheets and lists, keep controls calm and unboxed: `1dp` `hairline` dividers and borderless icons rather than nested bordered cards or decorative stripes that duplicate a badge's color.
- **Sheet navigation (`←` vs. `×`)**:
  - Single-level sheets show borderless `×` (or green `Close` text on full-height open lists) on the top-right to return to the resting/closed state.
  - Multi-level drill-in views inside the same sheet (e.g., **Station Launchpad** → **Line Focus**) show `← <Parent>` on the top-left to step back one level (matching Android system Back) and borderless `×` on the top-right to exit straight to the resting state.
- **Typography & numerals**: Display/headings/metrics use `Space Grotesk`; body/list labels use `Plus Jakarta Sans`; all counts, XP, distances, ratios, and timers use tabular numerals (`tnum`).

---

## 3. Iconography & Cross-Screen Consistency (NN/g #4 & Material 3)

- **Vector icons only**: Chevrons, close marks, back arrows, pins, checkmarks, and mode symbols are crisp vector icons from one consistent stroke family (`~2dp` rounded caps/joins, `18dp` inline, `24dp` nav/chevrons) — never raw keyboard characters (`^`, `x`, `o`).
- **Sibling screen parity**: Compare every screen in a flow side by side:
  - Identical expand chevrons, close buttons, drag pills, pill outline weights, corner radii, and header heights across sibling screens.
  - Consistent active state in navigation bars and filter chips for the scenario depicted.
  - Consistent copy voice matching `GLOSSARY.md` (plain language, zero technical jargon or avoided synonyms).

---

## 4. Mobile Usability Heuristics & Spatial Hygiene (NN/g + Material 3)

- **User control & freedom (NN/g #3)**: Clear, predictable escape hatch on every sheet/overlay/dialog; destructive actions isolated and confirmed; primary action stays reachable without awkward backtracking.
- **Spatial collisions & breathing room (NN/g #8)**:
  - Zero overlap between map labels, live vehicle pills, floating FABs (e.g., Recenter FAB `>= 12dp` clear of sheet top), mode filter chips, and status/cutout bars.
  - Zero redundant chrome competing with primary signal (every border, stripe, or badge must carry distinct meaning).
- **Visibility of system status & recovery (NN/g #1, #5, #9)**:
  - Designs and screens account for loading, empty, offline/stale, outside-HSL-area, permission-denied, and error states with clear next actions.
- **Touch targets & accessibility (Material 3 + WCAG 2.2 AA)**:
  - Interactive targets are `>= 48×48dp` with `>= 8dp` separation; primary actions sit in the lower thumb zone.
  - Text contrast `>= 4.5:1` (`>= 3:1` large text and non-text UI graphics); color is never the sole indicator of state.
  - TalkBack semantics (`contentDescription`, `heading()`, `liveRegion`), Reduced Motion degradation, and edge-to-edge system bar / cutout / IME insets are honored.

---

## 5. Completion Bar

Pass 7 is complete only when:
1. Every created/modified Penpot screen or Compose UI state has been **visually inspected** as a rendered image.
2. Sibling screens/states have been cross-checked for icon, border, variant, and navigation (`←` vs. `×`) consistency.
3. Every reported issue names the exact screen/component (`file:line` or Penpot board/node), the violated rule/heuristic, and a concrete fix.
