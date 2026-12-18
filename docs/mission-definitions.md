# Αρχιτεκτονική, μοντέλο αποστολών και παράδοση

## Αρχιτεκτονική

```mermaid
flowchart LR
    UI["Browser · HTML, CSS, JS"] -->|HTTP + session| Server["Java 21 · DemoServer"]
    Server --> Rules["mission · κανόνες και πρόοδος"]
    Server --> Accounts["account · λογαριασμοί, ομάδες, ShiftStore"]
    Accounts --> DB[("SQLite")]
    Server --> Clients["ArchiveWeather / AlpsArchiveClient"]
    Clients --> Providers["Wikidata · Swiss Transport · Open-Meteo"]
    Clients --> Snapshots["Ενσωματωμένα snapshots"]
```

Ο server ελέγχει τα sessions, τη συμμετοχή στην ομάδα, τους ρόλους, τα
προαπαιτούμενα και τις υποβολές. Ο browser παρουσιάζει την κατάσταση που
επιστρέφεται από τον server και συγχρονίζεται με polling. Η κοινή κατάσταση
ενημερώνεται με συγχρονισμένες ενέργειες. Η εγγραφή στην SQLite ολοκληρώνεται
πριν επιβεβαιωθεί η αλλαγή στον παίκτη, με επαναφορά ώστε να μπορεί να γίνει
νέα προσπάθεια σε αποτυχία αποθήκευσης.

### Δεδομένα και πρόοδος

| Πίνακας | Ρόλος |
| --- | --- |
| `accounts` | Λογαριασμοί, salted password hashes |
| `teams`, `team_members` | Κωδικός ομάδας, δημιουργός, μέλη |
| `team_shifts` | Πρόοδος του Φάρου, θέσεις, κοινά ευρήματα, χρόνος και revision |
| `alps_shifts` | Checkpoint JSON ανά λογαριασμό solo ή ομάδα, με ευρήματα, γρίφους, πίνακα, πόρισμα και χρόνο |

Οι παίκτες συνεχίζουν την αποστολή από το αποθηκευμένο checkpoint.
Στον Φάρο η επιτυχημένη βάρδια καθαρίζεται από την αποθηκευμένη ενεργή
πρόοδο, ώστε να μπορεί να ξεκινήσει επόμενη βάρδια. Στις Άλπεις διατηρείται
και το τελικό πόρισμα. Οι ρόλοι ομάδας επιλέγονται ξανά μετά από επανεκκίνηση.

## Μοντέλο αποστολών και τεχνικές αποφάσεις

- **ADR 1 — Ορισμοί αποστολών.** Το `src/main/resources/missions/catalog.properties`
  περιέχει σταθερά IDs, τίτλους, όρια παικτών και διαδρομές με τύπο γρίφου.
  Το `MissionDefinition` επικυρώνει τα δεδομένα και το `MissionProgress`
  διαχειρίζεται την πρόοδο διαδρομών. Οι υπάρχοντες τύποι, όπως
  `SequentialPuzzle`, χρησιμοποιούνται από Java. Οι δύο αποστολές έχουν
  ειδικούς handlers και UI για τη συμφωνημένη ροή τους.
  Η πλήρης προσθήκη αποστολής μόνο με δεδομένα παραμένει στο
  [#28](https://github.com/PantelisZara/EscapeHub/issues/28).
- **ADR 2 — Snapshots.** Τα ενσωματωμένα δεδομένα καθορίζουν τις σταθερές
  λύσεις. Οι προαιρετικές πραγματικές κλήσεις χρησιμοποιούν HTTPS, timeouts,
  έλεγχο μορφής και fallback στο snapshot σε αστοχία ή ασύμβατη αναθεώρηση.
  Βλ. [πηγές και snapshots](snapshots/README.md).
- **ADR 3 — Αποθήκευση.** SQLite μέσω JDBC για τοπική εκτέλεση και Docker.
  Η ομάδα και ο λογαριασμός προσδιορίζουν την πρόσβαση στην πρόοδο.
  Το Docker volume διατηρεί τα δεδομένα μεταξύ επανεκκινήσεων.

## HTTP API

Οι μεταβολές χρησιμοποιούν `application/x-www-form-urlencoded` και έλεγχο
Origin/session. Τα endpoints παιχνιδιού απαιτούν σύνδεση, ενώ όσα αφορούν
ομάδα ελέγχουν συμμετοχή και ρόλο. Οι απαντήσεις του παιχνιδιού είναι JSON.
Οι σελίδες login, ομάδας και lobby χρησιμοποιούν HTML και redirects.

| Μέθοδος / διαδρομή | Είσοδος / αποτέλεσμα |
| --- | --- |
| POST `/api/accounts` | `username, password` · εγγραφή και session |
| GET/POST `/login` | `username, password, next` · είσοδος |
| POST `/logout` | `confirm=yes` · λήξη session |
| GET/POST `/teams` | `name`, `code`, `leave` ή `delete` · ομάδα και συμμετοχή |
| GET/POST `/api/room` | `start=yes/resume/new` · βάρδια και κοινή κατάσταση |
| GET/POST `/api/engine-room` | `action, revision` · διαδοχικές ενέργειες |
| GET/POST `/api/radio` | `signal` · αποκωδικοποίηση |
| GET/POST `/api/archive` | `record` ή `setting` · επικύρωση δεδομένων |
| POST `/api/lantern` | `setting, power, message` · κοινή ολοκλήρωση |
| GET/POST `/alps` | `role` ή `mode=solo/team` · lobby/τρένο |
| GET/POST `/api/alps/interrogation` | `question` (+ `evidence`), `puzzle`, `board` ή `report` · κοινή κατάσταση |
| POST `/api/alps/terminal` | `action=search/weather/temperature/transfer` και αντίστοιχα `query/hour/record` · έρευνα δεδομένων |

Στις ατομικές Άλπεις προστίθεται `?solo` στα endpoints έρευνας.
Για το `puzzle` υποβάλλονται τα πεδία του συγκεκριμένου βήματος.
Ο πίνακας χρησιμοποιεί `board=pin/move/remove/link/unlink`, `id`,
`x,y` ή `other`. Το πόρισμα χρησιμοποιεί `report=select/submit` και
`suspect`. Συνήθη σφάλματα: 400 (μη έγκυρη φόρμα), 401 (απαιτείται
σύνδεση), 403 (πρόσβαση ή κλειδωμένο στάδιο), 409 (σύγκρουση/παλιά
κατάσταση), 422 (απόρριψη επιλογής), 503 (προσωρινή αστοχία).
Οι πραγματικές λύσεις και οι κανόνες παραμένουν στον server.

## Definition of Done

Ένα story ολοκληρώνεται όταν:

- Τα συμφωνημένα acceptance criteria καλύπτονται από κατάλληλες δοκιμές.
- Το PR συνδέεται με issue, έχει έγκριση άλλου μέλους και επιτυχές CI.
- Οι απαραίτητες οδηγίες, το API και το changelog έχουν ενημερωθεί.
- Η ομάδα επαληθεύει το αποτέλεσμα και συγχρονίζει το issue και το board.

Τα παραπάνω καταγράφονται ως ισχύον κριτήριο παράδοσης, όχι ως απόδειξη
ότι το ίδιο κείμενο είχε δημοσιευτεί στο Sprint 0.

## Αποδεικτικά και τελική παρουσίαση

- Η [v0.2.0](https://github.com/PantelisZara/EscapeHub/releases/tag/v0.2.0)
  έχει επιτυχές [Verify](https://github.com/PantelisZara/EscapeHub/actions/runs/50116263514)
  και [Container](https://github.com/PantelisZara/EscapeHub/actions/runs/50116263455).
- Ο [έλεγχος αποδοχής #87](https://github.com/PantelisZara/EscapeHub/pull/87)
  καταγράφει 137 δοκιμές, offline acceptance, Docker και mutation testing.
  Η αρχική πλήρης εκτέλεση PIT εντόπισε 265/300 (88%): 263 killed,
  2 timeouts, 21 survived, 14 χωρίς κάλυψη. Στοχευμένες επιπλέον δοκιμές
  εντόπισαν 7 προηγούμενους survivors, 1 ακάλυπτη μετάλλαξη και 1 timeout.
  Το 88% αφορά την αρχική εκτέλεση.
  Αναπαραγωγή με `./mvnw -B -Ppit test-compile org.pitest:pitest-maven:mutationCoverage`
  (PowerShell: `.\mvnw.cmd` αντί `./mvnw`).
- Το [Excel](../EscapeHub_Excel.xlsx) συνδέει τον σχεδιασμό με τα πραγματικά
  issues, milestones, PRs και καταγεγραμμένες εγκρίσεις.

### Πλάνο demo (8–10 λεπτά)

1. Εκκίνηση του συγκεκριμένου Docker tag με Compose από καθαρό checkout.
   Εμφάνιση έκδοσης/commit, εγγραφή δύο χρηστών και πρόσκληση σε ομάδα.
2. **Φάρος.** Δύο συνεδρίες, διαφορετική σειρά διερεύνησης, συμπληρωματικές
   πληροφορίες, κοινό ημερολόγιο και χωριστή επιβεβαίωση ολοκλήρωσης.
   Προετοιμασμένη βάρδια κοντά στο τέλος για οικονομία χρόνου.
3. **Άλπεις.** Επιλογή ρόλων, σύντομη ανάκριση, αναζήτηση πραγματικών
   δεδομένων, ανάκτηση προόδου, Evidence Board και κοινό πόρισμα.
   Προετοιμασμένη έρευνα επιτρέπει επίδειξη του τέλους.
4. Επίδειξη των snapshots, του server-side validation, ενός παράλληλου
   integration test και του CI. Κάθε μέλος εξηγεί ένα δικό του PR και review.
   Παρουσίαση του PIT, του ανοικτού #28 και των πραγματικών στοιχείων Scrum.

Για το offline demo χρειάζεται ήδη κατεβασμένο image. Η ενσωματωμένη
σελίδα Wikidata απαιτεί πρόσβαση στο Internet, οπότε μπορεί να έχει προηγηθεί
η απόκτηση του αναγνωριστικού. Τα υπόλοιπα δεδομένα διατίθενται στα snapshots.
