package gr.escapehub.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class AlpsArchiveClient {
    static final String STATION_ID = "8507483";
    static final LocalDate DATE = LocalDate.of(2025, 2, 14);
    private static final String ZONE = "Europe/Zurich";
    private static final int LIMIT = 32_768;
    private static final long TTL = 300_000;
    private final Map<String, Cached> cache = new LinkedHashMap<>();
    private final boolean live;
    private final Source source;
    private final List<Station> archivedStations = stations(snapshot("spiez-stations.json"));
    private final Station canonical = archivedStations.stream()
            .filter(station -> station.id().equals(STATION_ID)).findFirst().orElseThrow();
    private final List<Double> archivedWeather = temperatures(snapshot("spiez-weather.json"));

    record Station(String id, String name, double latitude, double longitude) { }
    record Results<T>(String source, List<T> values) { }
    private record Cached(String body, long expires) { }
    @FunctionalInterface interface Source { String read(String url) throws IOException; }

    AlpsArchiveClient(boolean live) {
        this(live, AlpsArchiveClient::download);
    }

    AlpsArchiveClient(boolean live, Source source) {
        this.live = live;
        this.source = source;
    }

    Results<Station> lookup(String query) throws IOException {
        boolean matchesSnapshot = "spiez".equals(query.toLowerCase(Locale.ROOT));
        if (live) {
            try {
                var results = stations(fetch("https://transport.opendata.ch/v1/locations?type=station&query=" + encode(query)));
                if (!matchesSnapshot || results.contains(canonical)) {
                    return new Results<>("live", results);
                }
            } catch (IOException | RuntimeException invalid) {
                if (!matchesSnapshot) {
                    throw new IOException("Station service unavailable", invalid);
                }
            }
        }
        if (!matchesSnapshot) {
            throw new IOException("No archived result for this search");
        }
        return new Results<>("archive", archivedStations);
    }

    Station canonicalStation() {
        return canonical;
    }

    Results<Double> weather(Station selected) {
        if (!canonical.equals(selected)) {
            throw new IllegalArgumentException("Unverified station");
        }
        if (live) {
            try {
                String url = "https://archive-api.open-meteo.com/v1/archive?latitude=" + selected.latitude()
                        + "&longitude=" + selected.longitude() + "&start_date=" + DATE + "&end_date=" + DATE
                        + "&timezone=" + encode(ZONE) + "&models=era5_land&hourly=temperature_2m";
                var values = temperatures(fetch(url));
                if (values.equals(archivedWeather)) {
                    return new Results<>("live", values);
                }
            } catch (IOException | RuntimeException unavailable) {
                // A verified, identical query has a canonical offline snapshot.
            }
        }
        return new Results<>("archive", archivedWeather);
    }

    boolean canonical(Station station) {
        return canonical.equals(station);
    }

    private static final int TRANSFER_HOUR = 19;
    private static final int COLD_THRESHOLD = -2;

    boolean correctTransfer(String hour, String record) {
        return Integer.toString(TRANSFER_HOUR).equals(hour) && "cold-office".equals(record)
                && archivedWeather.get(TRANSFER_HOUR) < COLD_THRESHOLD;
    }

    static String weatherEvidence(Results<Double> result) {
        String source = result.source().equals("live") ? "ζωντανή απάντηση" : "επαληθευμένο στιγμιότυπο";
        return "Spiez (8507483), " + DATE + " · " + TRANSFER_HOUR + ":00 " + ZONE + " · "
                + result.values().get(TRANSFER_HOUR).toString().replace('.', ',') + " °C. "
                + "Όριο της μυθοπλαστικής διαδικασίας: κάτω από " + COLD_THRESHOLD + " °C. "
                + "Open-Meteo / ERA5-Land (" + source + "), αναδρομική ωριαία εκτίμηση για την περιοχή.";
    }

    private String fetch(String url) throws IOException {
        synchronized (cache) {
            Cached existing = cache.get(url);
            if (existing != null && existing.expires() > System.currentTimeMillis()) {
                return existing.body();
            }
        }
        String body = source.read(url);
        synchronized (cache) {
            if (cache.size() >= 32) {
                cache.remove(cache.keySet().iterator().next());
            }
            cache.put(url, new Cached(body, System.currentTimeMillis() + TTL));
        }
        return body;
    }

    private static List<Station> stations(String json) {
        var results = new ArrayList<Station>();
        for (var entry : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("stations")) {
            JsonObject row = entry.getAsJsonObject();
            if (row.get("id").isJsonNull() || row.get("coordinate").isJsonNull()) {
                continue;
            }
            JsonObject position = row.getAsJsonObject("coordinate");
            if (!"WGS84".equals(position.get("type").getAsString())
                    || position.get("x").isJsonNull() || position.get("y").isJsonNull()) {
                continue;
            }
            double lat = position.get("x").getAsDouble();
            double lon = position.get("y").getAsDouble();
            String id = row.get("id").getAsString();
            if (Double.isFinite(lat) && Math.abs(lat) <= 90 && Double.isFinite(lon) && Math.abs(lon) <= 180
                    && id.matches("[0-9]{1,12}")) {
                results.add(new Station(id, row.get("name").getAsString(), lat, lon));
            }
        }
        return List.copyOf(results);
    }

    private static List<Double> temperatures(String json) {
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();
        var hourly = data.getAsJsonObject("hourly");
        var times = hourly.getAsJsonArray("time");
        var readings = hourly.getAsJsonArray("temperature_2m");
        if (!ZONE.equals(data.get("timezone").getAsString()) || data.get("utc_offset_seconds").getAsInt() != 3600
                || !"°C".equals(data.getAsJsonObject("hourly_units").get("temperature_2m").getAsString())
                || times.size() != 24 || readings.size() != 24) {
            throw new IllegalArgumentException("Unexpected weather metadata");
        }
        var values = new ArrayList<Double>();
        for (int hour = 0; hour < 24; hour++) {
            double value = readings.get(hour).getAsDouble();
            if (!DATE.atTime(hour, 0).toString().equals(times.get(hour).getAsString())
                    || !Double.isFinite(value) || Math.abs(value) > 80) {
                throw new IllegalArgumentException("Invalid hourly weather row");
            }
            values.add(value);
        }
        return List.copyOf(values);
    }

    private static String snapshot(String name) {
        try (var stream = AlpsArchiveClient.class.getResourceAsStream("/data/" + name)) {
            return new String(java.util.Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new IllegalStateException("Could not read alpine snapshot", missing);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String download(String url) throws IOException {
        var connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(2500);
        connection.setReadTimeout(3500);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "EscapeHub/1.0 (github.com/PantelisZara/EscapeHub)");
        try {
            if (connection.getResponseCode() != 200) {
                throw new IOException("Upstream HTTP " + connection.getResponseCode());
            }
            try (var input = connection.getInputStream()) {
                byte[] bytes = input.readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT) {
                    throw new IOException("Upstream response too large");
                }
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
