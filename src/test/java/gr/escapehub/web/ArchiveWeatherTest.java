package gr.escapehub.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ArchiveWeatherTest {
    private static final URI WIKIDATA = URI.create("https://wikidata.example/coordinates");
    private static final URI OPEN_METEO = URI.create("https://weather.example/archive");

    private final ArchiveWeather.ConnectionOpener opener = mock(ArchiveWeather.ConnectionOpener.class);
    private final HttpURLConnection connection = mock(HttpURLConnection.class);

    @Test
    void liveLookupPassesTheWikidataCoordinatesToOpenMeteo() throws IOException {
        var query = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/wikidata", exchange -> reply(exchange,
                "<api><value latitude=\"36.35780\" longitude=\"25.35707\""
                        + " globe=\"http://www.wikidata.org/entity/Q2\"/></api>"));
        server.createContext("/reverse", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            reply(exchange, fixture());
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();
            var coordinates = ArchiveWeather.live(URI.create(origin + "/wikidata"), URI.create(origin + "/reverse"), ArchiveWeather::open);
            assertThat(query.get()).contains("latitude=36.35780", "longitude=25.35707",
                    "start_date=2024-11-23", "hourly=wind_gusts_10m,wind_direction_10m");
            assertThat(coordinates.setting()).isEqualTo("3");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void skipsWeatherLookupWhenWikidataReturnsAnHttpError() throws IOException {
        when(opener.open(WIKIDATA)).thenReturn(connection);
        when(connection.getResponseCode()).thenReturn(503);

        assertThatThrownBy(() -> ArchiveWeather.live(WIKIDATA, OPEN_METEO, opener))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("HTTP 503");
        verify(opener).open(WIKIDATA);
        verifyNoMoreInteractions(opener);
    }

    @Test
    void reportsReadTimeoutWithoutWaitingOnTheNetwork() throws IOException {
        when(opener.open(WIKIDATA)).thenReturn(connection);
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getInputStream()).thenThrow(new SocketTimeoutException("Read timed out"));

        assertThatThrownBy(() -> ArchiveWeather.live(WIKIDATA, OPEN_METEO, opener))
                .isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    void rejectsSuccessfulResponseWithoutACoordinate() throws IOException {
        when(opener.open(WIKIDATA)).thenReturn(connection);
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream("<api/>".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> ArchiveWeather.live(WIKIDATA, OPEN_METEO, opener))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Expected one Wikidata coordinate");
    }

    @ParameterizedTest
    @CsvSource({"348, 3", "90, 2", "225, 5"})
    void directionOfThePeakGustDeterminesTheRequiredSetting(int degrees, String setting) throws IOException {
        String weather = fixture().replace("T17:00,60.8,348", "T17:00,60.8," + degrees);

        var archive = ArchiveWeather.parseWeather(weather);

        assertThat(archive.setting()).isEqualTo(setting);
    }

    @ParameterizedTest
    @CsvSource({"350, true", "90, false"})
    void liveRevisionsCannotChangeTheSnapshotSetting(int degrees, boolean acceptsLive) throws IOException {
        String revised = fixture().replace("T17:00,60.8,348", "T17:00,60.8," + degrees);
        var coordinates = mock(HttpURLConnection.class);
        var weather = mock(HttpURLConnection.class);
        when(coordinates.getResponseCode()).thenReturn(200);
        when(coordinates.getInputStream()).thenReturn(new ByteArrayInputStream(
                ("<api><value latitude=\"36.35780\" longitude=\"25.35707\""
                        + " globe=\"http://www.wikidata.org/entity/Q2\"/></api>").getBytes(StandardCharsets.UTF_8)));
        when(weather.getResponseCode()).thenReturn(200);
        when(weather.getInputStream()).thenReturn(new ByteArrayInputStream(revised.getBytes(StandardCharsets.UTF_8)));
        var archive = ArchiveWeather.load(true, uri ->
                uri.getHost().equals("www.wikidata.org") ? coordinates : weather);

        assertThat(archive.setting()).isEqualTo(ArchiveWeather.snapshot().setting());
        assertThat(archive).isEqualTo(acceptsLive ? ArchiveWeather.parseWeather(revised) : ArchiveWeather.snapshot());
    }

    @Test
    void failedLiveRequestUsesTheSnapshot() throws IOException {
        var archive = ArchiveWeather.load(true, uri -> { throw new SocketTimeoutException("Read timed out"); });

        assertThat(archive).isEqualTo(ArchiveWeather.snapshot());
    }

    @Test
    void rejectsAnAmbiguousPeakGust() throws IOException {
        String weather = fixture().replace("T16:00,55.8,330", "T16:00,60.8,330");

        assertThatThrownBy(() -> ArchiveWeather.parseWeather(weather))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("ambiguous peak");
    }

    private static String fixture() throws IOException {
        try (var resource = ArchiveWeatherTest.class.getResourceAsStream("/data/akrotiri-weather.csv")) {
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void reply(HttpExchange exchange, String xml) throws IOException {
        try (exchange) {
            byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
