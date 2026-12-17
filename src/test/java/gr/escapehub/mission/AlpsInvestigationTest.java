package gr.escapehub.mission;

import static org.assertj.core.api.Assertions.assertThat;

import gr.escapehub.mission.EvidenceBoard.Connection;
import gr.escapehub.mission.EvidenceBoard.Position;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AlpsInvestigationTest {
    @Test
    void completesALegacyInvestigationUsingTheOriginalStartTimeInSeconds() throws Exception {
        MissionDefinition mission;
        try (var catalog = new InputStreamReader(
                AlpsInvestigationTest.class.getResourceAsStream("/missions/catalog.properties"),
                StandardCharsets.UTF_8)) {
            mission = MissionDefinition.loadCatalog(catalog).get("elvetikes-alpeis");
        }
        var findings = Set.of(AlpsPuzzles.IDENTITY, AlpsInvestigation.WARRANT, AlpsInvestigation.LUGGAGE_SLIP,
                AlpsInvestigation.RESPONSIBILITY, AlpsInvestigation.OLD_STATEMENT, "vincent",
                AlpsInvestigation.TRANSFER, AlpsInvestigation.FALSE_ALIBI);
        var position = new Position(100, 100);
        var board = new EvidenceBoard(Map.of(
                AlpsPuzzles.IDENTITY, position, AlpsInvestigation.WARRANT, position,
                AlpsInvestigation.RESPONSIBILITY, position, AlpsInvestigation.OLD_STATEMENT, position,
                "person-vincent", position, "vincent", position,
                AlpsInvestigation.TRANSFER, position, AlpsInvestigation.FALSE_ALIBI, position), List.of(
                new Connection(AlpsPuzzles.IDENTITY, AlpsInvestigation.WARRANT),
                new Connection("richard-red", AlpsInvestigation.RESPONSIBILITY),
                new Connection(AlpsInvestigation.RESPONSIBILITY, AlpsInvestigation.OLD_STATEMENT),
                new Connection(AlpsInvestigation.OLD_STATEMENT, "person-vincent"),
                new Connection("vincent", AlpsInvestigation.TRANSFER),
                new Connection(AlpsInvestigation.TRANSFER, AlpsInvestigation.FALSE_ALIBI),
                new Connection("false-alibi", "person-vincent")));
        var investigation = new AlpsInvestigation();

        investigation.restore(new AlpsInvestigation.Checkpoint(
                findings, board, 8_000L, null, null, false, null, false), mission);
        investigation.start(25_000L);

        assertThat(investigation.stationVerified()).isTrue();
        assertThat(investigation.coldTemperatureFound()).isTrue();
        assertThat(investigation.puzzles(mission).solved("spiez-transfer")).isTrue();
        assertThat(investigation.report().suspect()).isEmpty();
        assertThat(investigation.updateReport(Map.of("report", "select", "suspect", "person-vincent"), 25_100L))
                .isEqualTo(200);
        assertThat(investigation.updateReport(Map.of("report", "submit", "suspect", "person-vincent"), 25_500L))
                .isEqualTo(200);
        assertThat(investigation.report().durationSeconds()).isEqualTo(17L);
    }

    @Test
    void verifiesTheArrivalOnlyBelowTheTemperatureLimit() {
        var investigation = new AlpsInvestigation();

        investigation.verifyWeather(-2.0);
        assertThat(investigation.selectTemperature("19")).isEqualTo(422);
        assertThat(investigation.coldTemperatureFound()).isFalse();

        investigation.verifyWeather(-2.1);
        assertThat(investigation.selectTemperature("19")).isEqualTo(200);
        assertThat(investigation.coldTemperatureFound()).isTrue();
    }
}
