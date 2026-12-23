# Πηγές του Φυλακίου

Το [Wikidata](https://www.wikidata.org/wiki/Q60750512) δίνει συντεταγμένες μέσω `P625` ([CC0](https://www.wikidata.org/wiki/Wikidata:Licensing)). Ο παίκτης καταχωρίζει το αναγνωριστικό από την ενσωματωμένη αναζήτηση.

Το [ωριαίο snapshot](../../src/main/resources/data/akrotiri-weather.csv) του Open-Meteo δίνει ριπές και διεύθυνση ανέμου στις 23/11/2024 (ERA5, ώρα Ελλάδας, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)). Η διεύθυνση της μέγιστης ριπής καθορίζει τη ρύθμιση. [Τεκμηρίωση Open-Meteo](https://open-meteo.com/en/docs/historical-weather-api) · [Κλήση για το snapshot](https://archive-api.open-meteo.com/v1/archive?latitude=36.35779&longitude=25.35706&start_date=2024-11-23&end_date=2024-11-23&hourly=wind_gusts_10m,wind_direction_10m&timezone=Europe%2FAthens&models=era5&format=csv)

Προεπιλογή το snapshot. `ESCAPEHUB_LIVE_ARCHIVE=true` ενεργοποιεί μια κλήση στην εκκίνηση, με fallback σε αστοχία ή αλλαγή της λύσης. Η αναζήτηση Wikidata χρειάζεται Internet.

Το [αρχικό JSON snapshot](akrotiri-lighthouse.json) καταγράφει τις πηγές Wikidata και Nominatim που χρησιμοποιήθηκαν στην v0.1.1. Η σημερινή αποστολή χρησιμοποιεί Wikidata και Open-Meteo.

## Spiez · Alpine terminal

Retrieved 2026-12-14. The snapshot resources are in `src/main/resources/data`.
- [Swiss Transport locations](https://transport.opendata.ch/v1/locations?query=Spiez&type=station)
  returned station 8507483 and nearby alternatives. WGS84 x is latitude 46.686394
  and y is longitude 7.680102. [Provider documentation](https://transport.opendata.ch/docs.html).
- [Open-Meteo ERA5-Land archive](https://archive-api.open-meteo.com/v1/archive?latitude=46.686394&longitude=7.680102&start_date=2025-02-14&end_date=2025-02-14&timezone=Europe%2FZurich&models=era5_land&hourly=temperature_2m)
  returned hourly temperature at 2 m in °C, in Europe/Zurich (UTC+01:00 on
  2025-02-14). [Provider documentation and attribution](https://open-meteo.com/en/docs/historical-weather-api).

Οι πηγές αποδίδονται στο τερματικό. Τα μετεωρολογικά δεδομένα αφορούν την περιοχή. Η ιστορία είναι φανταστική. Ο server κρατά το snapshot σε αστοχία ή ασύμβατη αναθεώρηση. `ESCAPEHUB_ALPS_LIVE=false` για offline λειτουργία.

Οι clients χρησιμοποιούν περιγραφικό User-Agent, timeouts και περιορισμό κλήσεων (cache στις Άλπεις). Τα tests χρησιμοποιούν fixtures και ελεγχόμενες αστοχίες.
