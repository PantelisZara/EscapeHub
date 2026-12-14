package gr.escapehub.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlpsArchiveClientTest {
    @Test
    void stationResultsRemainDistinctAndWeatherUsesValidatedCoordinatesAndFixedQuery() throws Exception {
        var requests = new AtomicInteger();
        var client = new AlpsArchiveClient(true, url -> {
            requests.incrementAndGet();
            if (url.contains("/locations")) {
                assertThat(url).contains("query=Spiez", "type=station");
                return resource("spiez-stations.json");
            }
            assertThat(url).contains("latitude=46.686394", "longitude=7.680102",
                    "start_date=2025-02-14", "end_date=2025-02-14",
                    "timezone=Europe%2FZurich", "models=era5_land", "hourly=temperature_2m");
            return resource("spiez-weather.json");
        });

        var stations = client.lookup("Spiez");
        assertThat(stations.values()).hasSizeGreaterThan(1);
        assertThat(stations.values().stream().filter(client::canonical)).containsExactly(client.canonicalStation());
        var weather = client.weather(client.canonicalStation());
        assertThat(weather.source()).isEqualTo("live");
        assertThat(weather.values().get(19)).isEqualTo(-3.1);
        assertThat(AlpsArchiveClient.weatherEvidence(weather)).contains("Open-Meteo, από την υπηρεσία", "-3,1 °C");
        assertThat(client.lookup("Spiez")).isEqualTo(stations);
        assertThat(client.weather(client.canonicalStation())).isEqualTo(weather);
        assertThat(requests).hasValue(2);
    }

    @Test
    void invalidOrRevisedDataUsesOnlyMatchingSnapshots() throws Exception {
        for (String invalid : new String[] {"null", "{broken", resource("spiez-weather.json").replace("-3.1", "null"),
                resource("spiez-weather.json").replace("-3.1", "-1.0")}) {
            var client = new AlpsArchiveClient(true, url -> invalid);
            assertThat(client.weather(client.canonicalStation()).source()).isEqualTo("archive");
            assertThat(client.lookup("Spiez").source()).isEqualTo("archive");
            assertThatThrownBy(() -> client.lookup("Bern")).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.weather(new AlpsArchiveClient.Station("1", "Bern", 1, 2)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var invalidCoordinates = new AlpsArchiveClient(true, url -> resource("spiez-stations.json")
                .replace("46.686394", "100"));
        assertThat(invalidCoordinates.lookup("Spiez").source()).isEqualTo("archive");
    }

    @Test
    void timeoutAndRateLimitRecoverToCanonicalAnswers() throws Exception {
        for (IOException failure : new IOException[] {new SocketTimeoutException(), new IOException("Upstream HTTP 429")}) {
            var client = new AlpsArchiveClient(true, url -> { throw failure; });
            assertThat(client.lookup("Spiez").source()).isEqualTo("archive");
            assertThat(client.weather(client.canonicalStation()).values().get(19)).isEqualTo(-3.1);
            assertThat(client.correctTransfer("19", "cold-office")).isTrue();
            assertThat(client.correctTransfer("20", "cold-office")).isFalse();
            assertThat(client.correctTransfer("19", "standard-train")).isFalse();
        }
    }

    private static String resource(String name) throws IOException {
        try (var stream = AlpsArchiveClientTest.class.getResourceAsStream("/data/" + name)) {
            return new String(Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
