package gr.escapehub.mission;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SequentialPuzzleTest {
    private static final List<String> STEPS = List.of("open-valve", "prime-pump", "start-generator");
    private final MissionProgress mission = new MissionProgress(List.of("archive", "engine-room", "radio"));

    private SequentialPuzzle engineRoom() {
        return new SequentialPuzzle(mission, "engine-room", STEPS, "power:240");
    }

    @Test
    void partialSequenceDoesNotRevealPower() {
        SequentialPuzzle puzzle = engineRoom();

        var afterValve = puzzle.act("open-valve");
        var afterPump = puzzle.act("prime-pump");

        assertThat(afterValve).isEmpty();
        assertThat(afterPump).isEmpty();
        assertThat(puzzle.completedSteps()).isEqualTo(2);
        assertThat(mission.solvedPaths()).isEmpty();
    }

    @Test
    void completingTheSequenceRevealsPowerAndSolvesOnlyTheEngineRoom() {
        SequentialPuzzle puzzle = engineRoom();
        puzzle.act("open-valve");
        puzzle.act("prime-pump");

        var finding = puzzle.act("start-generator");

        assertThat(finding).contains("power:240");
        assertThat(mission.solvedPaths()).containsExactly("engine-room");
        assertThat(mission.finalPuzzleAvailable()).isFalse();
    }

    @Test
    void wrongActionResetsTheAttemptWithoutSolvingThePath() {
        SequentialPuzzle puzzle = engineRoom();
        puzzle.act("open-valve");

        var finding = puzzle.act("start-generator");

        assertThat(finding).isEmpty();
        assertThat(puzzle.completedSteps()).isZero();
        assertThat(mission.solvedPaths()).isEmpty();
    }

    @Test
    void aFullRetryCanSolveThePathAfterAReset() {
        SequentialPuzzle puzzle = engineRoom();
        puzzle.act("open-valve");
        puzzle.act("start-generator");
        puzzle.act("prime-pump");

        puzzle.act("open-valve");
        puzzle.act("prime-pump");
        var finding = puzzle.act("start-generator");

        assertThat(finding).contains("power:240");
        assertThat(mission.solvedPaths()).containsExactly("engine-room");
    }

    @ParameterizedTest
    @MethodSource("wrongOrders")
    void alternateOrdersCannotBypassTheSequence(List<String> order) {
        SequentialPuzzle puzzle = engineRoom();

        for (String action : order) {
            assertThat(puzzle.act(action)).isEmpty();
        }

        assertThat(mission.solvedPaths()).isEmpty();
    }

    static Stream<List<String>> wrongOrders() {
        return Stream.of(
                List.of("open-valve", "start-generator", "prime-pump"),
                List.of("prime-pump", "open-valve", "start-generator"),
                List.of("prime-pump", "start-generator", "open-valve"),
                List.of("start-generator", "open-valve", "prime-pump"),
                List.of("start-generator", "prime-pump", "open-valve"));
    }

    @Test
    void repeatedOrUnknownActionsCannotSkipSteps() {
        SequentialPuzzle puzzle = engineRoom();
        puzzle.act("open-valve");

        assertThat(puzzle.act("open-valve")).isEmpty();
        assertThat(puzzle.completedSteps()).isEqualTo(0);
        assertThat(puzzle.act("power:240")).isEmpty();
        assertThat(mission.solvedPaths()).isEmpty();
    }

    @Test
    void completedPuzzleKeepsItsFindingWhenAnActionIsRetried() {
        SequentialPuzzle puzzle = engineRoom();
        STEPS.forEach(puzzle::act);

        assertThat(puzzle.act("start-generator")).contains("power:240");
        assertThat(puzzle.act("open-valve")).contains("power:240");
        assertThat(puzzle.completedSteps()).isEqualTo(3);
        assertThat(mission.solvedPaths()).containsExactlyInAnyOrder("engine-room");
    }

    @Test
    void separateRoomsCannotCombineTheirPartialSequences() {
        SequentialPuzzle first = engineRoom();
        MissionProgress other = new MissionProgress(List.of("engine-room"));
        SequentialPuzzle second = new SequentialPuzzle(other, "engine-room", STEPS, "power:240");

        first.act("open-valve");
        second.act("prime-pump");
        first.act("start-generator");

        assertThat(mission.solvedPaths()).isEmpty();
        assertThat(other.solvedPaths()).isEmpty();
    }

    @Test
    void differentMissionDataSupportsRepeatedStepsWithoutCoreChanges() {
        MissionProgress other = new MissionProgress(List.of("lens"));
        SequentialPuzzle puzzle = new SequentialPuzzle(other, "lens", List.of("turn", "turn"), "lens:aligned");

        assertThat(puzzle.act("turn")).isEmpty();
        assertThat(puzzle.act("turn")).contains("lens:aligned");
        assertThat(other.solvedPaths()).containsExactlyInAnyOrder("lens");
    }

    @Test
    void unknownPathIsRejectedBeforeAnyActions() {
        assertThatThrownBy(() -> new SequentialPuzzle(mission, "unknown", STEPS, "power:240")).isInstanceOf(IllegalArgumentException.class);
        assertThat(mission.solvedPaths()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidSteps")
    void emptyOrBlankSequenceIsRejected(List<String> steps) {
        assertThatThrownBy(() -> new SequentialPuzzle(mission, "engine-room", steps, "power:240")).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<List<String>> invalidSteps() {
        return Stream.of(List.of(), List.of("open-valve", " "));
    }

    @Test
    void blankFindingIsRejected() {
        assertThatThrownBy(() -> new SequentialPuzzle(mission, "engine-room", STEPS, " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void changingInputCannotChangeTheRequiredSequence() {
        List<String> steps = new ArrayList<>(STEPS);
        SequentialPuzzle puzzle = new SequentialPuzzle(mission, "engine-room", steps, "power:240");
        steps.clear();

        STEPS.forEach(puzzle::act);

        assertThat(mission.solvedPaths()).containsExactlyInAnyOrder("engine-room");
    }

    @Test
    void nullActionCannotCorruptAnAttempt() {
        SequentialPuzzle puzzle = engineRoom();
        puzzle.act("open-valve");

        assertThatThrownBy(() -> puzzle.act(null)).isInstanceOf(NullPointerException.class);
        assertThat(puzzle.completedSteps()).isEqualTo(1);
        assertThat(mission.solvedPaths()).isEmpty();
    }
}
