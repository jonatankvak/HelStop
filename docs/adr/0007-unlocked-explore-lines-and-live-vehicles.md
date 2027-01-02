---
status: accepted
---

# Unlocked Explore map, transit lines, and live vehicles

Explore now reloads **Transit Locations**, transit lines, and **Live Vehicles** for the visible map viewport across the entire **HSL Service Area**, connects tapping a **Transit Location** to a **Station Launchpad** and **Line Focus**, and keeps a focused line as a soft **Guided Line** during an **Ongoing Journey** (`JON-128`, `JON-129`).

Earlier Explore rules (`ADR-0004`) loaded stops only within 800 m of the player (or central Helsinki in **City Preview**) and hid transit lines and **Live Vehicles** from the player. In practice, that made **Transit Locations** feel disconnected from starting a **Journey**: tapping a stop was a dead end with no hint of what to ride, panning across the city revealed an empty map, and showcase users outside Helsinki could not feel the live network. Unlocking the viewport and exposing **Transit Hierarchy** lines and **Live Vehicles** turns Explore into an active exploration map while preserving **ADR-0004**'s real-GPS **Ride** verification and **ADR-0002**'s stops-only **Progression**.

## Decisions

- **Unlocked viewport-driven map**: `TransitMap` emits debounced visible bounds (`GeoBounds`) and zoom level. Explore reloads **Transit Locations** (via Digitransit `stopsByBbox`) and serving route metadata for the visible rectangle, caches viewport tiles and route patterns in Room's **API Cache** (`ADR-0003`), updates the Territory Pill to the **Territory** at the map center, and keeps Recenter returning to the player's GPS position (or central Helsinki in **City Preview**).
- **Transit Hierarchy (Option A)**: In the default `All` view, **Metro**, **Commuter Rail**, Tram, Ferry, and trunk bus lines render as the readable backbone. Local bus polylines appear only at street zoom (`>= 14.5`), when the `Bus` mode filter is active, or when a bus **Stop** or **Live Vehicle** is selected.
- **Lightweight Explore Live Vehicles**:
  - Area-wide HFP MQTT subscriptions run only at neighborhood zoom (`>= 12.5`) and filter HFP topics by transport mode (`/hfp/v2/journey/ongoing/vp/<mode>/...`) so hidden local buses are not downloaded.
  - Explore renders raw HFP positions, headings, and route codes with **zero** per-vehicle `fuzzyTrip` GraphQL lookups, and uses native MapLibre GeoJSON clustering below zoom `13.6` on a separate source from static route polylines.
  - During **Line Focus**, Explore subscribes to a single HFP route topic to display all **Live Vehicles** on that line citywide even when zoomed out.
- **Station Launchpad (row per direction)**: Tapping any **Transit Location** shows one row per departing route and direction (omitting terminus directions with no stops ahead), sorted by undiscovered XP ahead (`+XX XP · N new stops ahead` or `All found`).
- **Line Focus on a reusable Route Preview**: Tapping a direction row, a route polyline, or a **Live Vehicle** enters **Line Focus**, spotlighting the full route and its **Transit Locations** (discovered vs. `+10 XP`), dimming unrelated layers, providing a direction flip (`⇄`), and projecting new stops, XP, **Territory** progress, and **Challenge** completion through `ProgressionEngine`. Modeling this as a generic **Route Preview** ensures future destination routing ("Fastest vs. Max XP") reuses the same map spotlight and reward-projection primitives.
- **Guided Line during Ongoing Journey**: Starting an **Ongoing Journey** from **Line Focus** keeps that line softly drawn beneath the live `#D93829` trail as a visual guide. Ride matching remains unchanged and verifies whichever real HSL vehicle(s) the player actually rides.
- **Real GPS rule preserved**: Players outside the **HSL Service Area** can pan freely, inspect lines and **Live Vehicles**, and preview XP, while recording a **Journey** remains strictly real-GPS-only inside the **HSL Service Area**.

## Considered Options

- **Keeping passive nearby-only Explore (former `ADR-0004` Explore boundary)**: We built this first and dropped it because tapping a **Transit Location** offered no next step toward riding, panning outside 800 m showed an empty map, and showcase users outside Helsinki saw a static city.
- **Corridor bundling & `line-offset` fan-out (Option B) vs. Transit Hierarchy (Option A)**: Merging overlapping street corridors into dynamic offset bundles looks crisp on schematic maps, but handling forks and junctions cleanly requires a server-side topological GTFS graph. **Transit Hierarchy** works cleanly client-only with Digitransit patterns and MapLibre `minZoom` rules.
- **XP-driven line visibility (Option C) vs. Transit Hierarchy (Option A)**: Highlighting only lines with undiscovered stops helps veteran players, but for a new player every bus route is undiscovered, bringing back central-Helsinki bus clutter.
- **Grouped route rows with inline direction pills vs. row per direction in Station Launchpad**: Grouped rows save vertical space at major hubs, but row per direction immediately ranks the highest-XP departing direction at the top with zero extra taps.
- **In-app virtual/demo rides for outside-Helsinki showcase users vs. strictly real GPS**: Virtual rides would let remote reviewers trigger Journey Results without `adb` fake-ride tooling, but risk diluting trust in personal **Progression** (`ADR-0004`). Real GPS stays required for recording; debug fake rides remain debug-only.

## Consequences

- `ADR-0004`'s ride-matching, verification, offline, and real-GPS rules remain in force; only its earlier consequence excluding visible **Live Vehicles** from Explore is superseded by this ADR.
- Mode-filtered HFP subscriptions and skipping `fuzzyTrip` lookups on Explore avoid the ~100 MB/hour unfiltered central-Helsinki feed cost while keeping the map responsive.
- `:core:maps` must keep static route polylines and dynamic **Live Vehicle** points in separate GeoJSON sources so real-time vehicle ticks do not re-parse route geometries.
- `PRODUCT_BRIEF.md`, `FIRST_PLAYABLE.md`, `DESIGN.md`, `GLOSSARY.md`, `AGENTS.md`, and `HelStop — Explore` in Penpot are updated alongside this decision (`JON-129`).
