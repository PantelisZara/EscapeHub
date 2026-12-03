# EscapeHub — Το Τελευταίο Σήμα

Συνεργατικό παιχνίδι μυστηρίου για δύο παίκτες σε έναν απομονωμένο φάρο.

## Docker

Τρέξε την έκδοση 0.1.3 σε PowerShell (Docker Desktop με Linux containers), Linux ή macOS.

```sh
docker run --rm -p 127.0.0.1:8080:8080 -v escapehub-accounts:/var/lib/escapehub ghcr.io/panteliszara/escapehub:v0.1.3
```

Εναλλακτικά, από τον φάκελο του repo με το `compose.yaml`:

```sh
docker compose up --pull always
```

## Τοπική εκτέλεση

Απαιτείται Java 21. Από τον φάκελο του repo, τρέξε:

- Windows PowerShell: `New-Item -ItemType Directory -Force .cache/tmp`, μετά `.\mvnw.cmd verify`
- Linux και macOS: `mkdir -p .cache/tmp && ./mvnw verify`

```sh
java -jar target/escapehub.jar
```

Για ζωντανή ανάκτηση στο Φυλάκιο, όρισε `$env:ESCAPEHUB_LIVE_ARCHIVE = "true"` σε PowerShell ή `export ESCAPEHUB_LIVE_ARCHIVE=true` σε Linux/macOS πριν ξεκινήσεις τη Java. [Πηγές του Φυλακίου](docs/snapshots/README.md)

## Λογαριασμοί

Το τρέχον build χρησιμοποιεί SQLite στο `.data/escapehub.db` ή στο υπάρχον volume του Docker. Για αναβάθμιση, σταμάτησε πρώτα την παλιά εφαρμογή. Στην πρώτη εκκίνηση, οι λογαριασμοί από το γειτονικό `accounts.tsv` εισάγονται αυτόματα με τους υπάρχοντες κωδικούς. Το αρχείο TSV διατηρείται.

## Παιχνίδι

Άνοιξε το [παιχνίδι](http://127.0.0.1:8080). Στο τρέχον build, δημιούργησε λογαριασμό, συνδέσου και άνοιξε δωμάτιο. Στον ίδιο υπολογιστή, ο δεύτερος παίκτης ανοίγει [ξεχωριστή διεύθυνση](http://localhost:8080), συνδέεται με δικό του λογαριασμό και χρησιμοποιεί τον κωδικό δωματίου. Η έκδοση 0.1.3 χρησιμοποιεί προσωρινά ονόματα.

[Ιστορικό αλλαγών](CHANGELOG.md)
