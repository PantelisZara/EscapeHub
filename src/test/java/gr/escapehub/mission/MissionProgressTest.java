package gr.escapehub.mission;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MissionProgressTest {
    private static final List<String> LIGHTHOUSE_PATHS = List.of("archive", "engine-room", "radio");

    @Test
    void newMissionOffersThreePathsAndLocksTheFinalPuzzle() {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        assertThat(mission.availablePaths()).isEqualTo(LIGHTHOUSE_PATHS);
        assertThat(mission.solvedPaths()).isEmpty();
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"archive", "engine-room", "radio"})
    void anyPathCanBeSolvedFirst(String firstPath) {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        mission.recordSolved(firstPath);

        assertThat(mission.solvedPaths()).containsExactlyInAnyOrder(firstPath);
        assertThat(mission.availablePaths()).isEqualTo(LIGHTHOUSE_PATHS);
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @ParameterizedTest
    @MethodSource("pathOrders")
    void finalPuzzleUnlocksOnlyAfterAllThreePaths(List<String> order) {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        mission.recordSolved(order.get(0));
        assertThat(mission.finalPuzzleAvailable()).isFalse();
        mission.recordSolved(order.get(1));
        assertThat(mission.finalPuzzleAvailable()).isFalse();
        mission.recordSolved(order.get(2));

        assertThat(mission.finalPuzzleAvailable()).isTrue();
        assertThat(mission.solvedPaths()).containsExactlyInAnyOrderElementsOf(LIGHTHOUSE_PATHS);
    }

    static Stream<List<String>> pathOrders() {
        return Stream.of(LIGHTHOUSE_PATHS, List.of("radio", "archive", "engine-room"));
    }

    @ParameterizedTest(name = "archive={0}, engine={1}, radio={2} → lantern ready={3}")
    @CsvSource({
        "false, false, false, false",
        "true,  false, false, false",
        "false, true,  false, false",
        "false, false, true,  false",
        "true,  true,  false, false",
        "true,  false, true,  false",
        "false, true,  true,  false",
        "true,  true,  true,  true"
    })
    void lanternReadinessRequiresEveryPath(boolean archive, boolean engine, boolean radio, boolean ready) {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);
        if (archive) {
            mission.recordSolved("archive");
        }
        if (engine) {
            mission.recordSolved("engine-room");
        }
        if (radio) {
            mission.recordSolved("radio");
        }

        assertThat(mission.finalPuzzleAvailable()).isEqualTo(ready);
    }

    @Test
    void repeatedSolutionDoesNotUnlockOtherPaths() {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        mission.recordSolved("archive");
        mission.recordSolved("archive");
        mission.recordSolved("archive");

        assertThat(mission.solvedPaths()).containsExactlyInAnyOrder("archive");
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @Test
    void returnedProgressCannotChangeMissionState() {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);
        Set<String> earlierSnapshot = mission.solvedPaths();
        mission.recordSolved("archive");
        Set<String> currentSnapshot = mission.solvedPaths();

        assertThat(earlierSnapshot).isEmpty();
        assertThatThrownBy(() -> currentSnapshot.add("radio")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(mission.solvedPaths()).containsExactlyInAnyOrder("archive");
    }

    @Test
    void nullPathDoesNotChangeProgress() {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        assertThatThrownBy(() -> mission.recordSolved(null)).isInstanceOf(NullPointerException.class);
        assertThat(mission.solvedPaths()).isEmpty();
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @Test
    void separateMissionsDoNotShareProgress() {
        MissionProgress first = new MissionProgress(LIGHTHOUSE_PATHS);
        MissionProgress second = new MissionProgress(LIGHTHOUSE_PATHS);

        first.recordSolved("radio");

        assertThat(second.solvedPaths()).isEmpty();
        assertThat(second.finalPuzzleAvailable()).isFalse();
    }

    @Test
    void concurrentPlayersKeepBothSolvedPaths() throws Exception {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);
        mission.recordSolved("archive");
        CountDownLatch start = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> {
                start.await();
                mission.recordSolved("engine-room");
                return null;
            });
            var second = executor.submit(() -> {
                start.await();
                mission.recordSolved("radio");
                return null;
            });
            start.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        }

        assertThat(mission.solvedPaths()).containsExactlyInAnyOrderElementsOf(LIGHTHOUSE_PATHS);
        assertThat(mission.finalPuzzleAvailable()).isTrue();
    }

    @Test
    void smallerMissionUsesDifferentPathsWithoutChangingTheCore() {
        MissionProgress mission = new MissionProgress(List.of("lens", "logbook"));

        mission.recordSolved("logbook");
        assertThat(mission.finalPuzzleAvailable()).isFalse();
        mission.recordSolved("lens");

        assertThat(mission.finalPuzzleAvailable()).isTrue();
        assertThat(mission.availablePaths()).isEqualTo(List.of("lens", "logbook"));
    }

    @Test
    void changingInputDataCannotChangeAnExistingMission() {
        List<String> paths = new ArrayList<>(LIGHTHOUSE_PATHS);
        MissionProgress mission = new MissionProgress(paths);

        paths.clear();

        assertThat(mission.availablePaths()).isEqualTo(LIGHTHOUSE_PATHS);
        assertThat(mission.finalPuzzleAvailable()).isFalse();
        assertThatThrownBy(() -> mission.availablePaths().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", ""})
    void unknownPathCannotAdvanceProgress(String path) {
        MissionProgress mission = new MissionProgress(LIGHTHOUSE_PATHS);

        assertThatThrownBy(() -> mission.recordSolved(path)).isInstanceOf(IllegalArgumentException.class);
        assertThat(mission.solvedPaths()).isEmpty();
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @ParameterizedTest
    @MethodSource("invalidPaths")
    void invalidMissionDataIsRejected(List<String> paths) {
        assertThatThrownBy(() -> new MissionProgress(paths)).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<List<String>> invalidPaths() {
        return Stream.of(List.of(), List.of("archive", "archive"), List.of(" "));
    }
}
