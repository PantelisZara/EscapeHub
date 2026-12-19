package gr.escapehub.web;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

record ArchiveWeather(List<WindHour> hours) {
    static final String RECORD_ID = "Q60750512";
    static final String RECORD_TITLE = "Akrotiri lighthouse";
    static final LocalDate DATE = LocalDate.of(2024, 11, 23);
    static final int START_HOUR = 14;
    static final int END_HOUR = 17;
    static final List<String> DIRECTIONS = List.of("Β", "ΒΑ", "Α", "ΝΑ", "Ν", "ΝΔ", "Δ", "ΒΔ");
    static final List<Integer> POSITIONS = gr.escapehub.mission.TemplateSettings.LIGHTHOUSE.positions();
    static final URI WIKIDATA_API = URI.create("https://www.wikidata.org/w/api.php");
    private static final URI WIKIDATA = URI.create(
            WIKIDATA_API + "?action=wbgetclaims&entity=" + RECORD_ID + "&property=P625&format=xml");
    private static final URI OPEN_METEO = URI.create("https://archive-api.open-meteo.com/v1/archive");
    private static final String CSV_HEADER = "time,wind_gusts_10m (km/h),wind_direction_10m (°)";
    private static final int MAX_RESPONSE_BYTES = 32_768;

    record WindHour(int hour, double gust, int degrees) {
        int sector() {
            return ((degrees * 2 + 45) / 90) % DIRECTIONS.size();
        }

        String direction() {
            return DIRECTIONS.get(sector());
        }
    }

    String setting() {
        return setting(POSITIONS);
    }

    String setting(List<Integer> positions) {
        WindHour strongest = hours.get(START_HOUR);
        for (int hour = START_HOUR + 1; hour <= END_HOUR; hour++) {
            if (hours.get(hour).gust() > strongest.gust()) {
                strongest = hours.get(hour);
            }
        }
        return positions.get(strongest.sector()).toString();
    }

    static ArchiveWeather load(boolean liveArchive) throws IOException {
        return load(liveArchive, ArchiveWeather::open);
    }

    static ArchiveWeather load(boolean liveArchive, ConnectionOpener opener) throws IOException {
        ArchiveWeather verified = snapshot();
        if (liveArchive) {
            try {
                ArchiveWeather weather = live(WIKIDATA, OPEN_METEO, opener);
                if (weather.setting().equals(verified.setting())) {
                    System.out.println("Archive weather loaded from Wikidata and Open-Meteo.");
                    return weather;
                }
                System.err.println("Live archive changed the required setting; using the verified snapshot.");
            } catch (IOException unavailable) {
                System.err.println("Live archive unavailable; using the verified snapshot: " + unavailable.getMessage());
            }
        }
        return verified;
    }

    static ArchiveWeather snapshot() throws IOException {
        try (var resource = ArchiveWeather.class.getResourceAsStream("/data/akrotiri-weather.csv")) {
            if (resource == null) {
                throw new IOException("Missing Open-Meteo archive snapshot");
            }
            return parseWeather(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    static ArchiveWeather live(URI wikidata, URI openMeteo, ConnectionOpener opener) throws IOException {
        var coordinates = xml(read(wikidata, opener)).getElementsByTagName("value");
        if (coordinates.getLength() != 1) {
            throw new IOException("Expected one Wikidata coordinate");
        }
        Element coordinate = (Element) coordinates.item(0);
        if (!"http://www.wikidata.org/entity/Q2".equals(coordinate.getAttribute("globe"))) {
            throw new IOException("Wikidata coordinate is not on Earth");
        }
        String latitude = degrees(coordinate, "latitude", 90);
        String longitude = degrees(coordinate, "longitude", 180);
        URI weather = URI.create(openMeteo + "?latitude=" + latitude + "&longitude=" + longitude
                + "&start_date=" + DATE + "&end_date=" + DATE + "&hourly=wind_gusts_10m,wind_direction_10m"
                + "&timezone=Europe%2FAthens&models=era5&format=csv");
        return parseWeather(new String(read(weather, opener), StandardCharsets.UTF_8));
    }

    static ArchiveWeather parseWeather(String csv) throws IOException {
        List<String> lines = csv.lines().toList();
        int header = lines.indexOf(CSV_HEADER);
        if (header < 0 || lines.size() - header - 1 != 24) {
            throw new IOException("Expected a complete day of hourly Open-Meteo wind data");
        }
        List<WindHour> hours = new ArrayList<>();
        for (String line : lines.subList(header + 1, lines.size())) {
            String[] fields = line.split(",", -1);
            LocalDateTime time = DATE.atTime(hours.size(), 0);
            if (fields.length != 3 || !time.toString().equals(fields[0])) {
                throw new IOException("Unexpected time in Open-Meteo report");
            }
            try {
                double gust = Double.parseDouble(fields[1]);
                int degrees = Integer.parseInt(fields[2]);
                if (!Double.isFinite(gust) || gust < 0 || degrees < 0 || degrees > 360) {
                    throw new IOException("Out-of-range Open-Meteo wind data");
                }
                hours.add(new WindHour(time.getHour(), gust, degrees));
            } catch (NumberFormatException malformed) {
                throw new IOException("Invalid Open-Meteo wind data", malformed);
            }
        }
        double maximum = hours.subList(START_HOUR, END_HOUR + 1).stream().mapToDouble(WindHour::gust).max().orElseThrow();
        if (hours.subList(START_HOUR, END_HOUR + 1).stream().filter(hour -> hour.gust() == maximum).count() != 1) {
            throw new IOException("Open-Meteo report has an ambiguous peak gust");
        }
        return new ArchiveWeather(List.copyOf(hours));
    }

    private static String degrees(Element element, String attribute, int maximum) throws IOException {
        String value = element.getAttribute(attribute);
        if (!value.matches("-?[0-9]{1,3}(?:\\.[0-9]{1,15})?") || Math.abs(Double.parseDouble(value)) > maximum) {
            throw new IOException("Invalid archive coordinate: " + attribute);
        }
        return value;
    }

    static HttpURLConnection open(URI endpoint) throws IOException {
        return (HttpURLConnection) endpoint.toURL().openConnection();
    }

    static byte[] read(URI endpoint, ConnectionOpener opener) throws IOException {
        HttpURLConnection connection = opener.open(endpoint);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5_000);
        connection.setReadTimeout(5_000);
        connection.setRequestProperty("User-Agent", "EscapeHub/0.1 (https://github.com/PantelisZara/EscapeHub)");
        try {
            int status = connection.getResponseCode();
            if (status != 200) {
                throw new IOException(endpoint.getHost() + " returned HTTP " + status);
            }
            try (var response = connection.getInputStream()) {
                byte[] body = response.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (body.length > MAX_RESPONSE_BYTES) {
                    throw new IOException("Oversized archive response from " + endpoint.getHost());
                }
                return body;
            }
        } finally {
            connection.disconnect();
        }
    }

    static Element xml(byte[] body) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(body)).getDocumentElement();
        } catch (ParserConfigurationException | SAXException malformed) {
            throw new IOException("Could not read Wikidata response", malformed);
        }
    }

    @FunctionalInterface
    interface ConnectionOpener {
        HttpURLConnection open(URI endpoint) throws IOException;
    }
}
