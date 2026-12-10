# Mission definitions

`src/main/resources/missions/catalog.properties` is UTF-8 data with a list of stable mission IDs.
Each ID has a title, inclusive player bounds, and an optional list of `path-id:puzzle-type` pairs.
Use the existing Java puzzle types. A mission with no paths is a planning entry, not a playable route.
The Lighthouse uses this catalog at startup and retains its two fixed seats.

The catalog contains shareable metadata only. Puzzle answers and unlock conditions stay server-side.
Keep canonical content that must remain private out of the public Git repository, public image,
and static web resources. A private content loader is outside this issue.

## Proposed handoff for #18

Persist progress by stable mission ID and run ID, scoped to the authorized team or solo account.
Use path IDs from the definition as progress keys. Keep mutable progress and revisions separate from
the definition. This issue does not change the SQLite schema or define serialization for existing runs.
Confirm the stored state and migration format with the owner of #18 before implementing persistence.

## Alpine lobby

`/alps` uses the `elvetikes-alpeis` definition. Solo runs are scoped to the signed-in account.
Team runs are scoped to the existing team. Each participant selects one role, then the team creator
starts with two to four participants. The server distributes remaining roles at start and freezes
the assignments for that run. Leaving the team clears that member's selection and returns the
participants to the lobby if a run had started.

The lobby state lives in memory. After starting, players can select four carriages. Their panels
describe the investigation areas. Puzzles and saved progress for this mission follow separately.
The Lighthouse continues to use its existing route and storage.

The full-window scene uses a silent MP4 and a WebP poster as fallback. The carriage outlines
are traced in the 960 × 720 video coordinate space. Keep the train in the same position if
replacing the clip or update the SVG paths. Narrow screens can pan horizontally across the scene.
