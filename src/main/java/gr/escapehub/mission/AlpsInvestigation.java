package gr.escapehub.mission;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AlpsInvestigation {
    public static final String LUGGAGE_SLIP = "luggage-transfer-slip";
    public static final String WARRANT = "search-warrant";
    public static final String RESPONSIBILITY = "k17-technical-report";
    public static final String OLD_STATEMENT = "k17-next-of-kin";
    public static final String TRANSFER = "spiez-transfer-receipt";
    private static final String ACCESS = "simon-access";
    static final String FALSE_ALIBI = "vincent-spiez";

    private static final List<Dialogue> DIALOGUES = List.of(
            secondary("bruce", "Bruce Blue", "arrival", "Πρόσεξες τον White όταν επιβιβάστηκε;",
                    "Δεν πρόσεξα ποιος ανέβηκε τότε."),
            new Dialogue("bruce", "bruce", "Bruce Blue", "Πού είδες τον White;",
                    "Είδα τον White να πηγαίνει στις αποσκευές.", ""),
            secondary("bruce", "Bruce Blue", "company", "Είδες αν ο White ταξίδευε με παρέα;",
                    "Δεν ξέρω με ποιον ταξίδευε."),
            secondary("clara", "Clara Crimson", "talk", "Άκουσες τι είπαν ο White και ο Simon;",
                    "Δεν άκουσα τι είπαν."),
            secondary("clara", "Clara Crimson", "later", "Είδες πότε γύρισε ο White στη θέση του;",
                    "Όχι, δεν είδα πότε γύρισε."),
            new Dialogue("clara", "clara", "Clara Crimson", "Τι είδες κοντά στην πόρτα των αποσκευών;",
                    "Είδα τον Simon να του ανοίγει την πόρτα.", ""),
            new Dialogue("greta", "greta", "Greta Grey", "Άκουσες κάτι στον διάδρομο;",
                    "Άκουσα κλειδιά στον διάδρομο.", ""),
            secondary("greta", "Greta Grey", "faces", "Αναγνώρισες κανέναν στον διάδρομο;",
                    "Δεν μπορώ να πω ποιος ήταν εκεί."),
            secondary("greta", "Greta Grey", "voices", "Ξεχώρισες κάποια φωνή από τις αποσκευές;",
                    "Δεν ξεχώρισα κάποια φωνή."),
            secondary("oliver", "Oliver Olive", "faces", "Μπόρεσες να δεις ποιος ήταν μέσα;",
                    "Δεν μπόρεσα να αναγνωρίσω κανέναν."),
            new Dialogue("oliver", "oliver", "Oliver Olive", "Τι σου τράβηξε την προσοχή στις αποσκευές;",
                    "Είδα φως στο βαγόνι αποσκευών.", ""),
            secondary("oliver", "Oliver Olive", "duration", "Ξέρεις πόση ώρα είχε μείνει ανοιχτή η πόρτα;",
                    "Δεν ξέρω πόση ώρα."),
            secondary("vincent", "Vincent Violet", "witness", "Πρόσεξες ποιος πέρασε από τον διάδρομο;",
                    "Δεν πρόσεξα τους περαστικούς."),
            secondary("vincent", "Vincent Violet", "arrival", "Θυμάσαι πότε σταμάτησε το τρένο;",
                    "Δεν κοίταξα την ώρα."),
            new Dialogue("vincent", "vincent", "Vincent Violet", "Πού ήσουν στη διαδρομή;",
                    "Έμεινα στη θέση μου και διάβαζα.", ""),
            new Dialogue("simon", "simon", "Simon Silver", "Άνοιξες την πόρτα των αποσκευών;",
                    "Δεν άνοιξα την πόρτα σε κανέναν.", ""),
            secondary("simon", "Simon Silver", "tickets", "Πρόσεξες κάτι στα εισιτήρια των επιβατών;",
                    "Δεν έχω κάτι να αναφέρω για τα εισιτήρια."),
            secondary("simon", "Simon Silver", "witness", "Ξέρεις ποιος είδε τον White τελευταίος;",
                    "Δεν ξέρω ποιος τον είδε τελευταίος."),
            new Dialogue(ACCESS, "simon", "Simon Silver", "Παρουσίαση τεκμηρίου",
                    "Του άνοιξα για να πάρει το φάρμακό του. Δεν κατέγραψα την επίσκεψη.", "clara"),
            new Dialogue(FALSE_ALIBI, "vincent", "Vincent Violet", "Παρουσίαση τεκμηρίου",
                    "Βγήκα για να πάρω τα γυαλιά μου. Μετά γύρισα στη θέση μου.", TRANSFER));
    private static final List<Person> PEOPLE = DIALOGUES.stream()
            .filter(dialogue -> dialogue.id().equals(dialogue.npcId()))
            .map(dialogue -> new Person("person-" + dialogue.npcId(), dialogue.npcId(), dialogue.npc()))
            .toList();

    private static final List<Finding> DOCUMENTS = List.of(
            new Finding(AlpsPuzzles.IDENTITY, "", "Πραγματική ταυτότητα",
                    "Το βιβλιάριο του William White ταιριάζει με εκείνο του Richard Red.", false),
            new Finding(WARRANT, "", "Ένταλμα αναζήτησης", "Ο Richard Red είναι καταζητούμενος.", false),
            new Finding(LUGGAGE_SLIP, "", "Απόκομμα αποσκευής", "Ετικέτα " + AlpsPuzzles.BAG_TAG + ".", false),
            new Finding(RESPONSIBILITY, "", "Ευθύνη Richard",
                    "Ο Richard Red ευθύνεται για το περιστατικό στο οποίο πέθανε η Vera Violet πριν από πέντε χρόνια.",
                    false),
            new Finding(OLD_STATEMENT, "", "Σχέση Vincent με τη Vera",
                    "Η Vera ήταν η αδελφή μου. Γνωρίζω από την έρευνα ότι ο Richard Red ευθύνεται για τον θάνατό της.",
                    false),
            new Finding(TRANSFER, "", "Απόδειξη παραλαβής γυαλιών",
                    "Vincent Violet · Κεντρικά γραφεία Spiez · 14/02/2025 · 19:14. "
                            + "Υπέγραψαν ο παραλήπτης, ο υπάλληλος και ο Simon Silver.",
                    false));

    private final TemplateSettings.Alps settings;

    public AlpsInvestigation() {
        this(TemplateSettings.ALPS);
    }

    public AlpsInvestigation(TemplateSettings.Alps settings) {
        this.settings = settings;
    }

    private final Set<String> collected = new HashSet<>();
    private boolean stationVerified;
    private Double arrivalTemperature;
    private boolean coldTemperatureFound;
    private AlpsPuzzles puzzles;

    public record Question(String id, String npcId, String npc, String prompt, boolean requiresEvidence,
                           String findingId) { }

    public record Reply(String id, String npcId, String npc, String statement) { }

    public record Turn(int status, Reply reply) { }

    public record Person(String id, String npcId, String name) { }

    public List<Person> people() {
        return PEOPLE.stream().map(person -> new Person(person.id(), person.npcId(),
                settings.text(person.name()))).toList();
    }

    public record Finding(String id, String npcId, String npc, String statement, boolean contradiction) { }

    private static Dialogue secondary(String npcId, String npc, String topic, String prompt, String statement) {
        return new Dialogue(npcId + "-" + topic, npcId, npc, prompt, statement, "", false);
    }

    private record Dialogue(String id, String npcId, String npc, String prompt, String statement, String evidence,
                            boolean awardsFinding) {
        Dialogue(String id, String npcId, String npc, String prompt, String statement, String evidence) {
            this(id, npcId, npc, prompt, statement, evidence, true);
        }

        Finding finding() {
            return new Finding(id, npcId, npc, statement, !evidence.isEmpty());
        }
    }

    private EvidenceBoard board = new EvidenceBoard();
    private Long startedAtMillis;
    private Report report = new Report("", false, null);

    public record Report(String suspect, boolean needsReview, Long durationSeconds) { }

    public record Checkpoint(Set<String> findings, EvidenceBoard board, Long startedAtMillis, Report report,
                             AlpsPuzzles.LuggageCheckpoint luggage, boolean stationVerified,
                             Double arrivalTemperature, boolean coldTemperatureFound) { }

    public void start(long now) {
        if (startedAtMillis == null) {
            startedAtMillis = now;
        }
    }

    public Report report() {
        return report;
    }

    public boolean completed() {
        return report.durationSeconds() != null;
    }

    public int updateReport(Map<String, String> form, long now) {
        if (!board.readyForAccusation()) {
            return 403;
        }
        if (!form.keySet().equals(Set.of("report", "suspect"))) {
            return 400;
        }
        String suspect = form.get("suspect");
        if (PEOPLE.stream().noneMatch(person -> person.id().equals(suspect))) {
            return 422;
        }
        return switch (form.get("report")) {
            case "select" -> {
                if (completed()) {
                    yield 409;
                }
                report = new Report(suspect, false, null);
                yield 200;
            }
            case "submit" -> {
                if (!report.suspect().equals(suspect)) {
                    yield 409;
                }
                if (!completed()) {
                    report = "person-vincent".equals(suspect)
                            ? new Report(suspect, false, Math.max(0, now - startedAtMillis) / 1000)
                            : new Report(suspect, true, null);
                }
                yield 200;
            }
            default -> 400;
        };
    }

    public boolean boardAvailable() {
        return collected.contains(FALSE_ALIBI);
    }

    public EvidenceBoard.Edit editBoard(Map<String, String> form) {
        if (!boardAvailable()) {
            return new EvidenceBoard.Edit(403, board);
        }
        var available = new HashSet<>(collected);
        PEOPLE.forEach(person -> available.add(person.id()));
        return board.edit(form, available);
    }

    public Checkpoint checkpoint() {
        var luggage = puzzles == null ? null : puzzles.luggageCheckpoint();
        return new Checkpoint(Set.copyOf(collected), board, startedAtMillis, report, luggage,
                stationVerified, arrivalTemperature, coldTemperatureFound);
    }

    public void acceptBoard(EvidenceBoard updatedBoard) {
        board = updatedBoard;
    }

    public void restore(Checkpoint checkpoint, MissionDefinition mission) {
        collected.clear();
        collected.addAll(checkpoint.findings());
        report = checkpoint.report() == null ? new Report("", false, null) : checkpoint.report();
        board = checkpoint.board();
        startedAtMillis = checkpoint.startedAtMillis();
        // Older checkpoints only stored progress at the start or after the board opened.
        boolean legacyCompletedTerminal = checkpoint.luggage() == null && boardAvailable();
        var luggage = checkpoint.luggage() == null
                ? new AlpsPuzzles.LuggageCheckpoint(legacyCompletedTerminal, 0) : checkpoint.luggage();
        puzzles = new AlpsPuzzles(mission, settings);
        puzzles.restore(collected.contains(AlpsPuzzles.IDENTITY), collected.contains(TRANSFER), luggage);
        stationVerified = checkpoint.stationVerified() || legacyCompletedTerminal;
        arrivalTemperature = checkpoint.arrivalTemperature();
        coldTemperatureFound = checkpoint.coldTemperatureFound() || legacyCompletedTerminal;
    }

    public AlpsPuzzles puzzles(MissionDefinition mission) {
        if (puzzles == null) {
            puzzles = new AlpsPuzzles(mission, settings);
        }
        return puzzles;
    }

    public boolean canIdentify() {
        return collected.contains(ACCESS);
    }

    public boolean canOpenLuggage() {
        return collected.contains(AlpsPuzzles.IDENTITY) && collected.contains(LUGGAGE_SLIP);
    }

    public boolean canSearchSpiez() {
        return collected.contains(RESPONSIBILITY) && collected.contains(OLD_STATEMENT);
    }

    public boolean stationVerified() {
        return stationVerified;
    }

    public void verifyStation() {
        stationVerified = true;
    }

    public void verifyWeather(double temperature) {
        arrivalTemperature = temperature;
    }

    public boolean coldTemperatureFound() {
        return coldTemperatureFound;
    }

    public int selectTemperature(String hour) {
        if (!"19".equals(hour) || arrivalTemperature == null || arrivalTemperature >= -2) {
            return 422;
        }
        coldTemperatureFound = true;
        return 200;
    }

    public int acquireTransfer(String hour, String record, MissionDefinition mission) {
        if (!"cold-office".equals(record) || selectTemperature(hour) != 200) {
            return 422;
        }
        if (!collected.add(TRANSFER)) {
            return 409;
        }
        puzzles(mission).recordTransfer();
        return 200;
    }

    public void collectIdentity() {
        collected.add(AlpsPuzzles.IDENTITY);
    }

    public int examine(String id) {
        boolean available = switch (id) {
            case LUGGAGE_SLIP, WARRANT -> collected.contains(AlpsPuzzles.IDENTITY);
            case RESPONSIBILITY, OLD_STATEMENT -> puzzles != null && puzzles.solved(AlpsPuzzles.LUGGAGE);
            default -> false;
        };
        if (!available) {
            return 403;
        }
        return collected.add(id) ? 200 : 409;
    }

    public List<Question> questions() {
        return DIALOGUES.stream().filter(this::available)
                .map(item -> new Question(item.id(), item.npcId(), settings.text(item.npc()), settings.text(item.prompt()),
                        !item.evidence().isEmpty(), collected.contains(item.id()) ? item.id() : ""))
                .toList();
    }

    private boolean available(Dialogue dialogue) {
        return switch (dialogue.id()) {
            case ACCESS -> DIALOGUES.stream().filter(item -> item.awardsFinding() && item.evidence().isEmpty())
                    .allMatch(item -> collected.contains(item.id()));
            case FALSE_ALIBI -> collected.contains(TRANSFER);
            default -> true;
        };
    }

    public List<Finding> findings() {
        var findings = new java.util.ArrayList<Finding>();
        DIALOGUES.stream().filter(item -> !FALSE_ALIBI.equals(item.id()) && collected.contains(item.id()))
                .map(Dialogue::finding).forEach(findings::add);
        DOCUMENTS.stream().filter(item -> collected.contains(item.id())).forEach(findings::add);
        DIALOGUES.stream().filter(item -> FALSE_ALIBI.equals(item.id()) && collected.contains(item.id()))
                .map(Dialogue::finding).forEach(findings::add);
        return findings.stream().map(finding -> new Finding(finding.id(), finding.npcId(),
                settings.text(finding.npc()), settings.text(finding.statement()).replace(AlpsPuzzles.BAG_TAG, settings.bagTag()),
                finding.contradiction())).toList();
    }

    public Turn act(String id, String evidence) {
        Dialogue dialogue = DIALOGUES.stream().filter(item -> item.id().equals(id) && available(item))
                .findFirst().orElse(null);
        if (dialogue == null || (!evidence.isEmpty() && !collected.contains(evidence))
                || dialogue.evidence().isEmpty() != evidence.isEmpty()) {
            return new Turn(400, null);
        }
        if (collected.contains(id)) {
            return new Turn(409, null);
        }
        String statement = dialogue.statement();
        if (dialogue.evidence().equals(evidence)) {
            if (dialogue.awardsFinding()) {
                collected.add(id);
            }
        } else {
            statement = ACCESS.equals(id) ? "Αυτό δεν δείχνει ότι άνοιξα την πόρτα."
                    : "Αυτό δεν δείχνει ότι σηκώθηκα από τη θέση μου.";
        }
        return new Turn(200, new Reply(id, dialogue.npcId(), settings.text(dialogue.npc()), settings.text(statement)));
    }
}
