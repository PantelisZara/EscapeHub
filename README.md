# EscapeHub

Συνεργατικό παιχνίδι μυστηρίου.

Αποστολές:
- ***Το Τελευταίο Σήμα*** παιχνίδι δύο παικτών σε έναν απομονωμένο φάρο.
- ***Οι Ελβετικές Άλπεις*** μυστήριο σε τρένο για 1–4 παίκτες. Η έρευνα είναι διαθέσιμη έως το στάδιο 3.5.

## Docker

Τρέξε την έκδοση 0.1.5 σε PowerShell (Docker Desktop με Linux containers), Linux ή macOS.

```sh
docker run --rm -p 127.0.0.1:8080:8080 -v escapehub-accounts:/var/lib/escapehub ghcr.io/panteliszara/escapehub:v0.1.5
```

Για το image του `main` μέσω Compose, από τον φάκελο του repo:

```sh
docker compose up --pull always
```

## Τοπική εκτέλεση

Απαιτείται Java 21. Από τον φάκελο του repo, τρέξε:

- Windows PowerShell: `mkdir -p .cache/tmp`, μετά `.\mvnw.cmd verify`
- Linux και macOS: `mkdir -p .cache/tmp && ./mvnw verify`

```sh
java -jar target/escapehub.jar
```



## Παιχνίδι

Άνοιξε το `127.0.0.1:8080` και δημιούργησε λογαριασμό. Για τον Φάρο, δημιούργησε ομάδα και δώσε τον κωδικό πρόσκλησης στον δεύτερο παίκτη. Στον ίδιο υπολογιστή, μπορείς να συνδεθείς από `localhost:8080`. Στις «Ελβετικές Άλπεις» μπορείς να παίξεις μόνος ή με ομάδα και να επιλέξεις ρόλο.

[Ιστορικό αλλαγών](CHANGELOG.md)
