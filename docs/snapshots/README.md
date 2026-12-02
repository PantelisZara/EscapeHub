# Πηγές του Φυλακίου

Το Wikidata δίνει τις συντεταγμένες του [Φάρου Ακρωτηρίου](https://www.wikidata.org/wiki/Q60750512) από την ιδιότητα `P625`. Ο παίκτης χρησιμοποιεί την ενσωματωμένη σελίδα αναζήτησης του Wikidata και καταχωρίζει το αναγνωριστικό της εγγραφής στο παιχνίδι. Τα δεδομένα του Wikidata διατίθενται με [CC0](https://www.wikidata.org/wiki/Wikidata:Licensing).

Οι συντεταγμένες τροφοδοτούν το ιστορικό API του Open-Meteo. Το [ωριαίο snapshot](../../src/main/resources/data/akrotiri-weather.csv) καλύπτει τη βάρδια της 23/11/2024, σε ώρα Ελλάδας. Χρησιμοποιεί το μοντέλο ERA5, με ριπές σε km/h και διεύθυνση ανέμου σε μοίρες. Πρόκειται για ιστορική επανάλυση της οποίας τα δεδομένα παρέχονται από το Open-Meteo με [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Η εφαρμογή αντιστοιχίζει τις μοίρες στα οκτώ σημεία του ορίζοντα. [Τεκμηρίωση Open-Meteo](https://open-meteo.com/en/docs/historical-weather-api) · [Κλήση για το snapshot](https://archive-api.open-meteo.com/v1/archive?latitude=36.35779&longitude=25.35706&start_date=2024-11-23&end_date=2024-11-23&hourly=wind_gusts_10m,wind_direction_10m&timezone=Europe%2FAthens&models=era5&format=csv)

Η διεύθυνση του ανέμου την ώρα της μεγαλύτερης ριπής στο παράθυρο της βάρδιας καθορίζει τη ρύθμιση που δέχεται το Φυλάκιο και το φανάρι. Το demo φορτώνει το snapshot από προεπιλογή. Με ενεργό το `ESCAPEHUB_LIVE_ARCHIVE`, το ωριαίο δελτίο φορτώνεται μία φορά στην εκκίνηση. Ο server χρησιμοποιεί το snapshot όταν η ζωντανή απόκριση αποτυγχάνει ή έχει μη έγκυρα δεδομένα. Η ενσωματωμένη σελίδα αναζήτησης απαιτεί πρόσβαση στο Wikidata.

Το [παλαιότερο snapshot συντεταγμένων](akrotiri-lighthouse.json) κρατά την προέλευση των δεδομένων της πρώτης έκδοσης του γρίφου.
