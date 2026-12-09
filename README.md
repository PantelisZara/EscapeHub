# EscapeHub

Συνεργατικό παιχνίδι μυστηρίου.

Αποστολες:
- ***Το Tελευταίο Σήμα*** παιχνίδι δύο παικτών σε έναν απομονωμένο φάρο.
- ***Ελβετικές Άλπεις*** παιχνίδι 1 με 4 παίκτες μυστήριο δολοφονίας σε τρένο (WIP).

## Docker

Τρέξε την έκδοση 0.1.4 σε PowerShell (Docker Desktop με Linux containers), Linux ή macOS.

```sh
docker run --rm -p 127.0.0.1:8080:8080 -v escapehub-accounts:/var/lib/escapehub ghcr.io/panteliszara/escapehub:v0.1.4
```

Εναλλακτικά, από τον φάκελο του repo με το `compose.yaml`:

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

Άνοιξε το `127.0.0.1:8080` και δημιούργησε λογαριασμό. Για τον Φάρο, δημιούργησε ομάδα και δώσε τον κωδικό πρόσκλησης στον δεύτερο παίκτη. Στον ίδιο υπολογιστή, μπορείς να συνδεθείς από `localhost:8080`. Στις «Ελβετικές Άλπεις» είναι διαθέσιμη η επιλογή ρόλων για 1–4 παίκτες. Η έκδοση 0.1.4 χρησιμοποιεί προσωρινά ονόματα.

[Ιστορικό αλλαγών](CHANGELOG.md)
