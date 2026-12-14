package gr.escapehub.mission;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AlpsPuzzles {
    public static final String IDENTITY = "passenger-identity";
    public static final String LUGGAGE = "luggage-record";
    public static final String TIMELINE = "timeline-reconstruction";
    private static final List<String> TIMELINE_ORDER = List.of(
            "timeline-door", "timeline-stop", "timeline-encounter", "timeline-alarm");
    private static final Set<String> PREPARATION = Set.of("brace", "fold", "inspect", "transport");
    private static final Set<String> INSPECTION = Set.of("slide", "lift");

    public enum LuggageState {
        TRANSIT, SUPPORTED, INSPECTION, EXTENDED, OPEN
    }

    public record Move(int status, String feedback) { }

    public record Document(String id, String title, String birth, String mark, String seal) {
        List<String> features() {
            return List.of(birth, mark, seal);
        }
    }

    private static final Document PASSENGER = new Document(
            "passenger", "Καρτέλα επιβάτη · William White", "12/03/1971", "Λοξή διπλή γραμμή", "Ρ–408");
    private static final List<Document> ARCHIVE = List.of(
            new Document("A-09", "Εγγραφή A-09", "12/03/1971", "Κύκλος με τελεία", "Ρ–408"),
            new Document("B-14", "Εγγραφή B-14", "12/03/1971", "Λοξή διπλή γραμμή", "Ρ–408"),
            new Document("C-27", "Εγγραφή C-27", "12/03/1971", "Λοξή διπλή γραμμή", "Λ–126"));

    public static List<Document> documents() {
        return List.of(PASSENGER, ARCHIVE.get(0), ARCHIVE.get(1), ARCHIVE.get(2));
    }

    private final MissionProgress progress;
    private LuggageState luggage = LuggageState.TRANSIT;
    private int revision;

    AlpsPuzzles(MissionDefinition mission) {
        progress = new MissionProgress(mission.paths().stream().map(MissionDefinition.Path::id).toList());
    }

    public int reconstructTimeline(Map<String, String> form, boolean canArrange) {
        if (!canArrange) {
            return 403;
        }
        if (!form.keySet().equals(Set.of("puzzle", "order"))) {
            return 400;
        }
        List<String> order = List.of(form.get("order").split(",", -1));
        if (order.size() != TIMELINE_ORDER.size() || !order.containsAll(TIMELINE_ORDER)) {
            return 400;
        }
        if (solved(TIMELINE)) {
            return 409;
        }
        if (!order.equals(TIMELINE_ORDER)) {
            return 422;
        }
        progress.recordSolved(TIMELINE);
        return 200;
    }

    public int compare(Map<String, String> form) {
        if (!form.keySet().equals(Set.of("puzzle", "record", "passenger", "archive"))) {
            return 400;
        }
        if (solved(IDENTITY)) {
            return 409;
        }
        Document record = ARCHIVE.stream().filter(document -> document.id().equals(form.get("record")))
                .findFirst().orElse(null);
        if (record == null) {
            return 400;
        }
        if (!record.features().equals(PASSENGER.features()) || !"birth,mark,seal".equals(form.get("passenger"))
                || !"birth,mark,seal".equals(form.get("archive"))) {
            return 422;
        }
        progress.recordSolved(IDENTITY);
        return 200;
    }

    public Move move(Map<String, String> form, boolean solo, boolean examiner) {
        if (!form.keySet().equals(Set.of("puzzle", "action", "revision"))) {
            return new Move(400, "Άγνωστος χειρισμός.");
        }
        String action = form.get("action");
        if (!PREPARATION.contains(action) && !INSPECTION.contains(action)) {
            return new Move(400, "Άγνωστος χειρισμός.");
        }
        if (solved(LUGGAGE) || !Integer.toString(revision).equals(form.get("revision"))) {
            return new Move(409, "Η κατάσταση της αποσκευής έχει ήδη αλλάξει.");
        }
        // The lobby assigns DETECTIVE to exactly one authenticated seat.
        if (!solo && examiner != INSPECTION.contains(action)) {
            return new Move(403, "Αυτό το χειριστήριο ανήκει στην άλλη πλευρά της θήκης.");
        }
        LuggageState next = switch (action) {
            case "brace" -> luggage == LuggageState.TRANSIT ? LuggageState.SUPPORTED : luggage;
            case "fold" -> luggage == LuggageState.SUPPORTED ? LuggageState.TRANSIT : luggage;
            case "inspect" -> luggage == LuggageState.SUPPORTED ? LuggageState.INSPECTION : luggage;
            case "transport" -> luggage == LuggageState.INSPECTION ? LuggageState.SUPPORTED : luggage;
            case "slide" -> luggage == LuggageState.INSPECTION ? LuggageState.EXTENDED : luggage;
            case "lift" -> luggage == LuggageState.EXTENDED ? LuggageState.OPEN : luggage;
            default -> throw new IllegalStateException("Unknown luggage control");
        };
        if (next == luggage) {
            return new Move(422, blockedMove(action));
        }
        luggage = next;
        revision++;
        if (luggage == LuggageState.OPEN) {
            progress.recordSolved(LUGGAGE);
        }
        return new Move(200, "");
    }

    private String blockedMove(String action) {
        return switch (action) {
            case "brace" -> "Η βάση είναι ήδη ανοιχτή.";
            case "fold" -> luggage == LuggageState.TRANSIT ? "Η βάση είναι ήδη διπλωμένη."
                    : "Η βάση συγκρατεί τη θήκη όσο ο επιλογέας είναι στην Επιθεώρηση.";
            case "inspect" -> luggage == LuggageState.TRANSIT ? "Ο επιλογέας δεν γυρίζει με διπλωμένη βάση."
                    : "Ο επιλογέας είναι ήδη στην Επιθεώρηση.";
            case "transport" -> luggage == LuggageState.EXTENDED ? "Ο δίσκος προεξέχει και μπλοκάρει τη Μεταφορά."
                    : "Ο επιλογέας είναι ήδη στη Μεταφορά.";
            case "slide" -> luggage == LuggageState.EXTENDED ? "Ο δίσκος έχει φτάσει στο τέρμα."
                    : "Ο επιλογέας Μεταφορά κρατά τον δίσκο μέσα.";
            case "lift" -> "Η άρθρωση του καπακιού δεν ελευθερώνεται όσο ο δίσκος μένει μέσα.";
            default -> throw new IllegalStateException("Unknown luggage control");
        };
    }

    void resetPartialLuggage() {
        if (luggage != LuggageState.TRANSIT && luggage != LuggageState.OPEN) {
            luggage = LuggageState.TRANSIT;
            revision++;
        }
    }

    public boolean solved(String path) {
        return progress.solvedPaths().contains(path);
    }

    public LuggageState luggageState() {
        return luggage;
    }

    void recordTransfer() {
        progress.recordSolved("spiez-transfer");
    }

    public int revision() {
        return revision;
    }
}
