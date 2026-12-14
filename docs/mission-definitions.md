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
support document comparison, luggage inspection, interrogations and the Analyst terminal.
The Lighthouse continues to use its existing route and storage.

The scene uses a silent MP4 and a WebP poster as fallback. The carriage outlines share the
video’s 4:3 frame and are traced in 960 × 720 coordinates. A carriage opens its panel directly,
while the train stays in place. Narrow layouts fit all four carriage hotspots across the scene.

### Καταθέσεις στις Ελβετικές Άλπεις

Τα ευρήματα καταθέσεων καταγράφονται με σταθερό ID ανά ενεργό Alps lobby. Στο solo
ανήκουν στον παίκτη. Το endpoint επιστρέφει μόνο τις διαθέσιμες ερωτήσεις του
Ανακριτή και τα ευρήματα που έχουν ήδη αποκτηθεί. Οι επαναλήψεις δεν προσθέτουν
διπλό εύρημα. Το ημερολόγιο διαβάζει τα ίδια ευρήματα από οποιοδήποτε βαγόνι.
Το `npcId` παραμένει σταθερό όταν αλλάζει το όνομα που εμφανίζεται στην οθόνη.

Η κατάσταση των καταθέσεων ακολουθεί τη διάρκεια ζωής του Alps lobby στη μνήμη.
Το `ShiftStore` του #18 αποθηκεύει την πρόοδο του Φάρου. Η αποθήκευση της προόδου
των Άλπεων μετά από επανεκκίνηση χρειάζεται ξεχωριστή αλλαγή.

Η σήμανση νέας ερώτησης στο βαγόνι προκύπτει από διαθέσιμη ερώτηση του server.
Οι αντιφάσεις επισημαίνονται μόνο όταν ο server επιστρέψει το αντίστοιχο εύρημα.
Τα έγγραφα, η αποσκευή και το τερματικό καταγράφουν ευρήματα στο ίδιο ημερολόγιο.
Το χρονολόγιο και ο πλήρης πίνακας τεκμηρίων ανήκουν στις εργασίες #65–#67.

Οι ανακρίσεις έχουν έναν γύρο αρχικών ερωτήσεων ανά πρόσωπο και χωριστό γύρο για
την παρουσίαση τεκμηρίου. Οι γύροι μοιράζονται το ίδιο ενεργό lobby με τα ευρήματα.
Η έκδοση κάθε γύρου απορρίπτει παλιές ή διπλές επιλογές. Μετά από άστοχη επιλογή
ο Ανακριτής μπορεί να επανεξετάσει τον γύρο. Το ημερολόγιο καταγράφει μόνο
επικυρωμένα ευρήματα και διατηρεί τα ίδια IDs για τις επόμενες εργασίες.
