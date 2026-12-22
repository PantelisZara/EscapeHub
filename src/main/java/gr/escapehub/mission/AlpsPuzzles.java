package gr.escapehub.mission;

import java.util.List;
import java.util.Set;

public final class AlpsPuzzles {
    public static final String IDENTITY = "passenger-identity";
    public static final String LUGGAGE = "luggage-record";
    public static final String BAG_TAG = "A-17";
    private static final Set<String> MATCH_FIELDS = Set.of("birth", "signature", "health");

    public record Document(String id, String title, String birth, String signature, String health) {
        List<String> features() {
            return List.of(birth, signature, health);
        }
    }

    private static final Document PASSENGER = new Document(
            "passenger", "William White", "12/03/1971", "white", TemplateSettings.ALPS.medical());
    private static final List<Document> DOCUMENTS = List.of(PASSENGER,
            new Document("A-09", "Bruce Blue", "12/03/1971", "blue", TemplateSettings.ALPS.otherMedical()),
            new Document("B-14", "Richard Red", "12/03/1971", "white", TemplateSettings.ALPS.medical()),
            new Document("C-27", "Simon Silver", "23/09/1969", "silver", TemplateSettings.ALPS.medical()));

    private final MissionProgress progress;
    private final TemplateSettings.Alps settings;
    private final List<Document> records;
    private int wrongCodes;

    AlpsPuzzles(MissionDefinition mission) {
        this(mission, TemplateSettings.ALPS);
    }

    AlpsPuzzles(MissionDefinition mission, TemplateSettings.Alps settings) {
        this.settings = settings;
        progress = new MissionProgress(mission.paths().stream().map(MissionDefinition.Path::id).toList());
        records = DOCUMENTS.stream().map(document -> new Document(document.id(), settings.text(document.title()),
                document.birth().replace("1971", settings.year()), document.signature(),
                document.health().equals(PASSENGER.health()) ? settings.medical() : settings.otherMedical())).toList();
    }

    public List<Document> visibleDocuments() {
        return records;
    }

    public static List<Document> documents() {
        return DOCUMENTS;
    }

    public int compare(String id, String fields) {
        Document record = records.stream().skip(1).filter(document -> document.id().equals(id))
                .findFirst().orElse(null);
        if (record == null) {
            return 400;
        }
        if (solved(IDENTITY)) {
            return 409;
        }
        List<String> selected = List.of(fields.split(",", -1));
        if (!record.features().equals(records.getFirst().features())
                || selected.size() != MATCH_FIELDS.size() || !selected.containsAll(MATCH_FIELDS)) {
            return 422;
        }
        progress.recordSolved(IDENTITY);
        return 200;
    }

    public int unlock(String code) {
        if (!code.matches("[0-9]{4}")) {
            return 400;
        }
        if (solved(LUGGAGE)) {
            return 409;
        }
        if (!settings.year().equals(code)) {
            wrongCodes = Math.min(3, wrongCodes + 1);
            return 422;
        }
        progress.recordSolved(LUGGAGE);
        return 200;
    }

    public boolean showCodeHint() {
        return wrongCodes >= 3;
    }

    public boolean solved(String path) {
        return progress.solvedPaths().contains(path);
    }

    public record LuggageCheckpoint(boolean solved, int wrongCodes) { }

    LuggageCheckpoint luggageCheckpoint() {
        return new LuggageCheckpoint(solved(LUGGAGE), wrongCodes);
    }

    void restore(boolean identity, boolean transfer, LuggageCheckpoint luggage) {
        if (identity) {
            progress.recordSolved(IDENTITY);
        }
        if (luggage.solved()) {
            progress.recordSolved(LUGGAGE);
        }
        wrongCodes = luggage.wrongCodes();
        if (transfer) {
            recordTransfer();
        }
    }

    void recordTransfer() {
        progress.recordSolved("spiez-transfer");
    }
}
