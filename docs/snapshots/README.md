# Πηγές του Φυλακίου

Το Wikidata δίνει τις συντεταγμένες του [Φάρου Ακρωτηρίου](https://www.wikidata.org/wiki/Q60750512) από την ιδιότητα `P625`. Ο παίκτης χρησιμοποιεί την ενσωματωμένη σελίδα αναζήτησης του Wikidata και καταχωρίζει το αναγνωριστικό της εγγραφής στο παιχνίδι. Τα δεδομένα του Wikidata διατίθενται με [CC0](https://www.wikidata.org/wiki/Wikidata:Licensing).

Οι συντεταγμένες τροφοδοτούν το ιστορικό API του Open-Meteo. Το [ωριαίο snapshot](../../src/main/resources/data/akrotiri-weather.csv) καλύπτει τη βάρδια της 23/11/2024, σε ώρα Ελλάδας. Χρησιμοποιεί το μοντέλο ERA5, με ριπές σε km/h και διεύθυνση ανέμου σε μοίρες. Πρόκειται για ιστορική επανάλυση της οποίας τα δεδομένα παρέχονται από το Open-Meteo με [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Η εφαρμογή αντιστοιχίζει τις μοίρες στα οκτώ σημεία του ορίζοντα. [Τεκμηρίωση Open-Meteo](https://open-meteo.com/en/docs/historical-weather-api) · [Κλήση για το snapshot](https://archive-api.open-meteo.com/v1/archive?latitude=36.35779&longitude=25.35706&start_date=2024-11-23&end_date=2024-11-23&hourly=wind_gusts_10m,wind_direction_10m&timezone=Europe%2FAthens&models=era5&format=csv)

Η διεύθυνση του ανέμου την ώρα της μεγαλύτερης ριπής στο παράθυρο της βάρδιας καθορίζει τη ρύθμιση που δέχεται το Φυλάκιο και το φανάρι. Το demo φορτώνει το snapshot από προεπιλογή. Με ενεργό το `ESCAPEHUB_LIVE_ARCHIVE`, το ωριαίο δελτίο φορτώνεται μία φορά στην εκκίνηση. Ο server χρησιμοποιεί το snapshot όταν η ζωντανή απόκριση αποτυγχάνει ή έχει μη έγκυρα δεδομένα. Η ενσωματωμένη αναζήτηση απαιτεί σύνδεση στο Wikidata ακόμη και με το snapshot
καιρού. Οι αυτοματοποιημένες δοκιμές χρησιμοποιούν το γνωστό ID της εγγραφής.
Οι ζωντανές κλήσεις κατά την εκκίνηση έχουν timeout 5 s για σύνδεση και 5 s για
ανάγνωση ανά υπηρεσία.

Το [παλαιότερο snapshot συντεταγμένων](akrotiri-lighthouse.json) κρατά την προέλευση των δεδομένων της πρώτης έκδοσης του γρίφου.

## Spiez · Alpine terminal

Τα snapshots [σταθμού](../../src/main/resources/data/spiez-stations.json) και
[θερμοκρασίας](../../src/main/resources/data/spiez-weather.json) λήφθηκαν στις
2026-12-14 και περιλαμβάνονται στο JAR.
- [Swiss Transport locations](https://transport.opendata.ch/v1/locations?query=Spiez&type=station)
  returned station 8507483 and nearby alternatives. WGS84 x is latitude 46.686394
  and y is longitude 7.680102. [Provider documentation](https://transport.opendata.ch/docs.html).
- [Open-Meteo ERA5-Land archive](https://archive-api.open-meteo.com/v1/archive?latitude=46.686394&longitude=7.680102&start_date=2025-02-14&end_date=2025-02-14&timezone=Europe%2FZurich&models=era5_land&hourly=temperature_2m)
  returned hourly temperature at 2 m in °C, in Europe/Zurich (UTC+01:00 on
  2025-02-14). [Provider documentation and attribution](https://open-meteo.com/en/docs/historical-weather-api).

Ο server χρησιμοποιεί τον επαληθευμένο σταθμό για να σχηματίσει το σταθερό
ερώτημα Open-Meteo. Ζωντανό δελτίο γίνεται δεκτό όταν οι 24 ωριαίες τιμές
συμπίπτουν με το snapshot. Σε timeout, σφάλμα, αλλαγή του δελτίου ή απρόσμενη
απόκριση χρησιμοποιείται το αποθηκευμένο αποτέλεσμα του ίδιου ερωτήματος.
Η αναζήτηση Spiez έχει snapshot για τον σταθμό. Με
`ESCAPEHUB_ALPS_LIVE=false` παραλείπονται και οι δύο πάροχοι.

Οι κλήσεις χρησιμοποιούν περιγραφικό User-Agent, timeout σύνδεσης 2,5 s,
timeout ανάγνωσης 3,5 s και όριο απόκρισης 32 KiB. Η cache κρατά έως 32
αποκρίσεις για 5 λεπτά. Η επανάλυση εκτιμά συνθήκες περιοχής. Το σενάριο και
τα αρχεία προσώπων αποτελούν μυθοπλασία. Η αναφορά στους παρόχους εμφανίζεται
στο τερματικό.
