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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ArchiveCoordinatesTest {
    private static final URI WIKIDATA = URI.create("https://wikidata.example/coordinates");
    private static final URI NOMINATIM = URI.create("https://nominatim.example/reverse");

    private final ArchiveCoordinates.ConnectionOpener opener = mock(ArchiveCoordinates.ConnectionOpener.class);
    private final HttpURLConnection connection = mock(HttpURLConnection.class);

    @Test
    void liveLookupPassesTheWikidataCoordinatesToNominatim() throws IOException {
        var query = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/wikidata", exchange -> reply(exchange,
                "<api><value latitude=\"36.35780\" longitude=\"25.35707\""
                        + " globe=\"http://www.wikidata.org/entity/Q2\"/></api>"));
        server.createContext("/reverse", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            reply(exchange, "<reversegeocode><result osm_type=\"node\" osm_id=\"1446175116\""
                    + " lat=\"36.3577023\" lon=\"25.3571183\"/></reversegeocode>");
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();
            var coordinates = ArchiveCoordinates.live(URI.create(origin + "/wikidata"), URI.create(origin + "/reverse"));
            assertThat(query.get()).isEqualTo("format=xml&lat=36.35780&lon=25.35707&zoom=18&addressdetails=0&accept-language=en");
            assertThat(coordinates).isEqualTo(new ArchiveCoordinates("36.35780, 25.35707", "36.3577023, 25.3571183"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void skipsReverseLookupWhenWikidataReturnsAnHttpError() throws IOException {
        when(opener.open(WIKIDATA)).thenReturn(connection);
        when(connection.getResponseCode()).thenReturn(503);

        assertThatThrownBy(() -> ArchiveCoordinates.live(WIKIDATA, NOMINATIM, opener))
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

        assertThatThrownBy(() -> ArchiveCoordinates.live(WIKIDATA, NOMINATIM, opener))
                .isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    void rejectsSuccessfulResponseWithoutACoordinate() throws IOException {
        when(opener.open(WIKIDATA)).thenReturn(connection);
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream("<api/>".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> ArchiveCoordinates.live(WIKIDATA, NOMINATIM, opener))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Expected one value");
    }

    private static void reply(HttpExchange exchange, String xml) throws IOException {
        try (exchange) {
            byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
