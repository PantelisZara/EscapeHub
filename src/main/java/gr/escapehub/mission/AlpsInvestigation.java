package gr.escapehub.mission;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AlpsInvestigation {
    public static final String TRANSFER = "spiez-transfer-receipt";
    private static final String WEATHER_ID = "spiez-temperature-context";
    private static final Finding RECEIPT = new Finding(TRANSFER, "", "Δελτίο παραλαβής · Σπιτς",
            "14/02/2025, 19:14 στο Spiez · Παραλαβή LS-07/SPZ. Ο Vincent Violet έδειξε ταυτότητα "
                    + "και πήρε τη θήκη γυαλιών από το στεγασμένο γραφείο. "
                    + "Ο Simon Silver έλεγξε το όνομα και τη θέση του. Υπέγραψαν και οι δύο μαζί με τον υπάλληλο.", false);
    private static final List<Finding> ARCHIVE = List.of(
            new Finding("k17-technical-report", "", "Κ-17 · Τεχνική έκθεση",
                    "«Τεχνική υπηρεσία · Έκθεση διερεύνησης. Ο Richard Red υπέγραψε την εντολή συνέχισης, παρότι η γραπτή εισήγηση απαιτούσε "
                            + "διακοπή. Η πραγματογνωμοσύνη συνδέει την απόφαση με το θανατηφόρο συμβάν.»", false),
            new Finding("k17-register-amendment", "", "Κ-17 · Αίτημα τροποποίησης μητρώου",
                    "Ο Richard Red ζήτησε να αφαιρεθούν από τη δημόσια εγγραφή "
                            + "η εντολή συνέχισης και το όνομα του υπογράφοντος. Το χαρτί καταγράφει μόνο το αίτημα.", false),
            new Finding("k17-next-of-kin", "", "Κ-17 · Γνωστοποίηση συγγενή",
                    "«Υπηρεσία ενημέρωσης · Αντίγραφο επίδοσης. Θανούσα: Vera Violet. Παραλήπτης γνωστοποίησης: "
                            + "Vincent Violet, αδελφός.»", false));

    private static final List<Dialogue> DIALOGUES = List.of(
            equivalent("bruce-sightline", Npc.BRUCE, "Τι έβλεπες από τη θέση σου μετά την αναχώρηση;",
                    "Από το τραπεζάκι δίπλα στο παράθυρο είδα τον White να πηγαίνει προς τις αποσκευές."),
            new Dialogue("bruce", Npc.BRUCE, "Είδες τον White μετά την αναχώρηση; Προς τα πού πήγαινε;",
                    "Έγραφα στο τετράδιό μου κοντά στο παράθυρο. Είδα τον White να περνά προς τις αποσκευές.", "", false),
            neutral("bruce-door", Npc.BRUCE, "Έβλεπες ποιος άνοιξε την πόρτα των αποσκευών;",
                    "Από τη θέση μου έβλεπα τον διάδρομο, αλλά όχι την πόρτα των αποσκευών."),
            neutral("clara-conversation", Npc.CLARA, "Άκουσες τον White να μιλά με κάποιον;",
                    "Όχι. Από τον διάδρομο άκουγα μόνο το τρένο."),
            equivalent("clara-unlock", Npc.CLARA, "Είδες αν και πώς άνοιξε η πόρτα για τον White;",
                    "Ήμουν στον διάδρομο. Είδα τον ελεγκτή να ξεκλειδώνει την πόρτα για τον White."),
            new Dialogue("clara", Npc.CLARA, "Ποιον είδες κοντά στην πόρτα των αποσκευών;",
                    "Ο White πέρασε προς τις αποσκευές. Ο ελεγκτής τού ξεκλείδωσε την πόρτα.", "", false),
            new Dialogue("vincent", Npc.VINCENT, "Πότε είδες τελευταία φορά τον William White;",
                    "Τον είδα όταν επιβιβάστηκε. Ύστερα έμεινα στη θέση μου, διαβάζοντας.", "", false),
            equivalent("vincent-alibi", Npc.VINCENT, "Πού βρισκόσουν μετά την επιβίβαση;",
                    "Στη θέση μου, διαβάζοντας. Τον White τον είχα δει μόνο όταν επιβιβάστηκε."),
            neutral("vincent-sightline", Npc.VINCENT, "Έβλεπες την πόρτα των αποσκευών από τη θέση σου;",
                    "Όχι. Από τη θέση μου δεν μπορούσα να δω ποιος μπήκε."),
            equivalent("greta-corridor", Npc.GRETA, "Τι θυμάσαι από τον διάδρομο μετά την αναχώρηση;",
                    "Ήμουν στο τηλέφωνο. Άκουσα κλειδιά, αλλά δεν είδα ποιος περνούσε."),
            new Dialogue("greta", Npc.GRETA, "Άκουσες κάτι από την πλευρά των αποσκευών μετά την αναχώρηση;",
                    "Μιλούσα στο τηλέφωνο κοντά στην πόρτα. Άκουσα κλειδιά, αλλά δεν είδα ποιος περνούσε.", "", false),
            neutral("greta-corroboration", Npc.GRETA, "Μπορεί κάποιος άλλος να επιβεβαιώσει ποιος ήταν στον διάδρομο;",
                    "Μιλούσα με μια φίλη που δεν ήταν στο τρένο. Δεν ξέρει ποιος πέρασε."),
            equivalent("oliver-light", Npc.OLIVER, "Παρατήρησες φως ή κίνηση στις αποσκευές;",
                    "Γύριζα από τον διάδρομο όπου έψαχνα το εισιτήριό μου. Τότε είδα φως στο βαγόνι αποσκευών."),
            neutral("oliver-occupants", Npc.OLIVER, "Μπορούσες να αναγνωρίσεις κάποιον μέσα στις αποσκευές;",
                    "Όχι. Από τον διάδρομο δεν έβλεπα το εσωτερικό του βαγονιού."),
            new Dialogue("oliver", Npc.OLIVER, "Τι πρόσεξες περνώντας από τον διάδρομο;",
                    "Έψαχνα το εισιτήριό μου. Είδα φως στο βαγόνι αποσκευών όταν γύρισα στη θέση μου.", "", false),
            new Dialogue("simon", Npc.SIMON, "Ξεκλείδωσες τις αποσκευές για κάποιον σε αυτή τη διαδρομή;",
                    "Η πόρτα είναι κλειδωμένη. Σε αυτή τη διαδρομή δεν την άνοιξα για κανέναν.", "", false),
            equivalent("simon-access-control", Npc.SIMON, "Πώς ελέγχεις την πρόσβαση στις αποσκευές κατά τη βάρδια;",
                    "Κρατώ τα κλειδιά μαζί μου. Σε αυτή τη διαδρομή δεν άνοιξα την πόρτα για κανέναν."),
            neutral("simon-log-policy", Npc.SIMON, "Τι καταγράφεις συνήθως στο βιβλίο βάρδιας;",
                    "Σημειώνω τα έκτακτα περιστατικά της βάρδιας."),
            new Dialogue("simon-access", Npc.SIMON, "Τι απαντάς στη μαρτυρία για την πόρτα των αποσκευών;",
                    "Του άνοιξα για ένα φάρμακο που ξέχασε στη βαλίτσα του. Δεν το σημείωσα στο βιβλίο βάρδιας.",
                    "clara", true),
            new Dialogue("vincent-spiez", Npc.VINCENT, "Τι συνέβη στη στάση του Σπιτς;",
                    "Βγήκα για τα γυαλιά μου. Ο Simon μού είπε να τα πάρω από το γραφείο και να υπογράψω. "
                            + "Ύστερα γύρισα στη θέση μου.", TRANSFER, true));

    private AlpsPuzzles puzzles;

    public AlpsPuzzles puzzles(MissionDefinition mission) {
        if (puzzles == null) {
            puzzles = new AlpsPuzzles(mission);
        }
        return puzzles;
    }

    void resetPartialLuggage() {
        if (puzzles != null) {
            puzzles.resetPartialLuggage();
        }
    }

    public void collectPuzzleFinding(String path) {
        if (puzzles != null && puzzles.solved(path)) {
            collected.add(path);
            if (AlpsPuzzles.LUGGAGE.equals(path)) {
                collected.add("luggage-transfer-slip");
            }
        }
    }

    private boolean stationVerified;
    private String weatherEvidence;

    public void verifyStation() {
        stationVerified = true;
    }

    public boolean stationVerified() {
        return stationVerified;
    }

    public void verifyWeather(String evidence) {
        if (!collected.contains(TRANSFER)) {
            weatherEvidence = evidence;
        }
    }

    public boolean acquireTransfer(MissionDefinition mission) {
        if (weatherEvidence == null || !collected.add(TRANSFER)) {
            return false;
        }
        collected.add(WEATHER_ID);
        puzzles(mission).recordTransfer();
        return true;
    }

    public void acquireArchive() {
        ARCHIVE.forEach(finding -> collected.add(finding.id()));
    }

    private final Set<String> collected = new LinkedHashSet<>();

    private final Set<String> asked = new HashSet<>();

    private final Map<String, Round> rounds = new HashMap<>();

    private record Round(int revision, boolean blocked, boolean complete, String lastQuestion) {
    }

    public record Question(String id, String npcId, String npc, String prompt, boolean requiresEvidence,
                           int revision, boolean blocked, boolean complete, boolean asked, String findingId) {
    }

    public record Reply(String id, String npcId, String npc, String statement) {
    }

    public record Turn(int status, Reply reply) {
    }

    private static Dialogue neutral(String id, Npc npc, String prompt, String statement) {
        return new Dialogue(id, npc, prompt, statement, "", false, "");
    }

    private static Dialogue equivalent(String id, Npc npc, String prompt, String statement) {
        return new Dialogue(id, npc, prompt, statement, "", false, npc.id);
    }

    public record Finding(String id, String npcId, String npc, String statement, boolean contradiction) {
    }

    private enum Npc {
        BRUCE("bruce", "Bruce Blue"),
        CLARA("clara", "Clara Crimson"),
        VINCENT("vincent", "Vincent Violet"),
        GRETA("greta", "Greta Grey"),
        OLIVER("oliver", "Oliver Olive"),
        SIMON("simon", "Simon Silver");

        private final String id;
        private final String displayName;

        Npc(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }
    }

    private record Dialogue(String id, Npc npc, String prompt, String statement, String evidence,
                            boolean contradiction, String findingId) {
        Dialogue(String id, Npc npc, String prompt, String statement, String evidence, boolean contradiction) {
            this(id, npc, prompt, statement, evidence, contradiction, id);
        }

        String roundId() {
            return evidence.isEmpty() ? npc.id : id;
        }

        Question question(Round round, boolean asked) {
            return new Question(id, npc.id, npc.displayName, prompt, !evidence.isEmpty(),
                    round.revision(), round.blocked(), round.complete(), asked,
                    round.complete() && id.equals(round.lastQuestion()) ? findingId : "");
        }

        Finding finding() {
            return new Finding(id, npc.id, npc.displayName, statement, contradiction);
        }
    }

    public List<Question> questions() {
        return DIALOGUES.stream().filter(this::available)
                .map(dialogue -> dialogue.question(round(dialogue), asked.contains(dialogue.id()))).toList();
    }

    public List<Finding> findings() {
        var findings = new java.util.ArrayList<>(DIALOGUES.stream()
                .filter(dialogue -> collected.contains(dialogue.id())).map(Dialogue::finding).toList());
        if (collected.contains(AlpsPuzzles.IDENTITY)) {
            findings.add(new Finding(AlpsPuzzles.IDENTITY, "", "Έγγραφα ταυτότητας",
                    "Η καρτέλα του William White και η εγγραφή B-14 ανήκουν στο ίδιο πρόσωπο: Richard Red.", false));
        }
        if (collected.contains(AlpsPuzzles.LUGGAGE)) {
            findings.add(new Finding(AlpsPuzzles.LUGGAGE, "", "Δελτίο συμβάντος Κ-17",
                    "«Θανούσα: Vera Violet. Συμβάν προ πενταετίας. Η τεχνική έκθεση φυλάσσεται χωριστά.»", false));
        }
        if (collected.contains("luggage-transfer-slip")) {
            findings.add(new Finding("luggage-transfer-slip", "", "Απόδειξη παραλαβής φακέλου",
                    "«Παραλήφθηκε αντίγραφο του φακέλου Κ-17. Κωδικός παραλήπτη: B-14. "
                            + "Πρωτότυπο: κεντρικό αρχείο.»", false));
        }
        if (puzzles != null && puzzles.solved(AlpsPuzzles.TIMELINE)) {
            findings.add(new Finding(AlpsPuzzles.TIMELINE, "", "Χρονολόγιο βάρδιας",
                    "19:00 · Κίνηση πόρτας αποσκευών. 19:14 · Παραλαβή LS-07/SPZ στο Spiez. "
                            + "19:30 · Συνάντηση στον διάδρομο. 19:32 · Συναγερμός. "
                            + "19:34 · Ο White βρέθηκε πεσμένος δίπλα στις αποσκευές. Ώρα Ελβετίας.", false));
            findings.add(new Finding("timeline-eyewitness", "", "Κατάθεση συνοδού",
                    "«Στο Spiez συνόδευσα πίσω στο τρένο τον επιβάτη που είχε μόλις παραλάβει τη θήκη "
                            + "γυαλιών στο γραφείο (LS-07/SPZ). Αργότερα, δίπλα στις αποσκευές, "
                            + "είδα τον ίδιο επιβάτη να σπρώχνει τον White. Ειδοποίησα τον ελεγκτή.»", false));
            findings.add(new Finding("timeline-response", "", "Αναφορά ελεγκτή και πρώτων βοηθειών",
                    "Ο Simon Silver βρήκε τον White στον διάδρομο δίπλα στις αποσκευές. "
                            + "Σύμφωνα με τις πρώτες βοήθειες, το τραύμα στο κεφάλι ταιριάζει με πτώση.", false));
        }
        if (collected.contains(TRANSFER)) {
            findings.add(new Finding(WEATHER_ID, "", "Θερμοκρασία στο Spiez", weatherEvidence, false));
            findings.add(RECEIPT);
        }
        ARCHIVE.stream().filter(finding -> collected.contains(finding.id())).forEach(findings::add);
        return findings;
    }

    public Turn act(String id, String evidence, int revision, boolean reconsider) {
        Dialogue dialogue = DIALOGUES.stream().filter(candidate -> candidate.id().equals(id))
                .filter(this::available).findFirst().orElse(null);
        if (dialogue == null) {
            return new Turn(400, null);
        }
        Round round = round(dialogue);
        if (revision != round.revision() || round.complete() || reconsider != round.blocked()) {
            return new Turn(409, null);
        }
        if (reconsider) {
            rounds.put(dialogue.roundId(), new Round(revision + 1, false, false, round.lastQuestion()));
            return new Turn(200, null);
        }
        if (dialogue.evidence().isEmpty() ? !evidence.isEmpty() : !collected.contains(evidence)) {
            return new Turn(400, null);
        }
        boolean relevant = dialogue.evidence().equals(evidence);
        boolean awarded = relevant && !dialogue.findingId().isEmpty();
        if (awarded) {
            collected.add(dialogue.findingId());
        }
        asked.add(id);
        rounds.put(dialogue.roundId(), new Round(revision + 1, !awarded, awarded, id));
        String answer = relevant ? dialogue.statement() : dialogue.npc() == Npc.VINCENT
                ? "Αυτό το τεκμήριο δεν δείχνει ότι σηκώθηκα από τη θέση μου."
                : "Η κατάθεση αυτή δεν λέει ποιος ξεκλείδωσε την πόρτα.";
        return new Turn(200, new Reply(id, dialogue.npc().id, dialogue.npc().displayName, answer));
    }

    private Round round(Dialogue dialogue) {
        return rounds.getOrDefault(dialogue.roundId(), new Round(0, false, false, ""));
    }

    private boolean available(Dialogue dialogue) {
        return dialogue.evidence().isEmpty()
                || (collected.contains(dialogue.evidence()) && collected.contains(dialogue.npc().id));
    }
}
