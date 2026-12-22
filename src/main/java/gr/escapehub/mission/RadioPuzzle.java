package gr.escapehub.mission;

import java.util.List;
import java.util.stream.Collectors;

public final class RadioPuzzle {
    private static final String PATH = "radio";
    public static final List<String> MORSE_DIGITS = List.of(
            "−−−−−", "·−−−−", "··−−−", "···−−", "····−",
            "·····", "−····", "−−···", "−−−··", "−−−−·");

    public static String morse(String digits) {
        return digits.chars().mapToObj(digit -> MORSE_DIGITS.get(digit - '0'))
                .collect(Collectors.joining(" / "));
    }
    private final MissionProgress mission;
    private final String signal;

    public RadioPuzzle(MissionProgress mission, String signal) {
        this.mission = mission;
        this.signal = signal;
    }

    public String signal() {
        return signal;
    }

    public boolean confirm(String answer) {
        if (!signal.equals(answer)) {
            return false;
        }
        mission.recordSolved(PATH);
        return true;
    }

    public String message() {
        return mission.solvedPaths().contains(PATH) ? signal : null;
    }
}
