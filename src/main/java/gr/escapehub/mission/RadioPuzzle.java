package gr.escapehub.mission;

public final class RadioPuzzle {
    private static final String PATH = "radio";
    private static final String MESSAGE = "Τρεις σύντομες αναλαμπές";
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
        return mission.solvedPaths().contains(PATH) ? MESSAGE : null;
    }
}
