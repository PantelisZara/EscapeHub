package gr.escapehub.mission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class MissionDefinitionTest {
    private static final String CATALOG = """
            missions=trial
            trial.title=Trial
            trial.minPlayers=1
            trial.maxPlayers=4
            trial.paths=sample-lock:sequential
            """;

    @Test
    void loadsADataDefinedPathAndReusesTheExistingSequentialPuzzle() throws Exception {
        var mission = MissionDefinition.loadCatalog(new StringReader(CATALOG)).get("trial");
        var path = mission.paths().getFirst();
        var progress = new MissionProgress(java.util.List.of(path.id()));
        var puzzle = new SequentialPuzzle(progress, path.id(), java.util.List.of("turn", "lift"), "sample-finding");

        assertThat(puzzle.act("turn")).isEmpty();
        assertThat(puzzle.act("lift")).contains("sample-finding");
        assertThat(path.type()).isEqualTo(MissionDefinition.PuzzleType.SEQUENTIAL);
        assertThat(progress.finalPuzzleAvailable()).isTrue();
    }

    @Test
    void productionDefinitionsHaveDifferentPlayerRanges() throws Exception {
        try (var source = new InputStreamReader(Objects.requireNonNull(
                getClass().getResourceAsStream("/missions/catalog.properties")), StandardCharsets.UTF_8)) {
            var definitions = MissionDefinition.loadCatalog(source);
            var lighthouse = definitions.get("lighthouse");
            var train = definitions.get("elvetikes-alpeis");

            assertThat(lighthouse.acceptsPlayerCount(1)).isFalse();
            assertThat(lighthouse.acceptsPlayerCount(2)).isTrue();
            assertThat(lighthouse.acceptsPlayerCount(3)).isFalse();
            for (int players = 1; players <= 4; players++) {
                assertThat(train.acceptsPlayerCount(players)).isTrue();
            }
            assertThat(train.acceptsPlayerCount(0)).isFalse();
            assertThat(train.acceptsPlayerCount(5)).isFalse();
        }
    }

    @Test
    void rejectsUnknownTypesDuplicateIdsInvalidLimitsAndSolutionFields() {
        assertInvalid(CATALOG.replace("sequential", "unknown"), "UNKNOWN");
        assertInvalid(CATALOG.replace("missions=trial", "missions=trial,trial"), "Duplicate mission ID");
        assertInvalid(CATALOG.replace("sample-lock:sequential", "sample-lock:sequential,sample-lock:radio"),
                "Duplicate path ID");
        assertInvalid(CATALOG.replace("maxPlayers=4", "maxPlayers=0"), "Invalid mission metadata");
        assertInvalid(CATALOG + "trial.solution=private\n", "Unexpected mission catalog properties");
    }

    private static void assertInvalid(String catalog, String message) {
        assertThatIllegalArgumentException().isThrownBy(() -> MissionDefinition.loadCatalog(new StringReader(catalog)))
                .withMessageContaining(message);
    }
}
