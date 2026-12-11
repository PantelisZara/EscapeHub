package gr.escapehub.mission;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class AlpsInvestigation {
    private static final List<Dialogue> DIALOGUES = List.of(
            new Dialogue("adrian", Npc.ADRIAN, "Πού ήσουν μετά την αναχώρηση;",
                    "Έγραφα στο τετράδιό μου κοντά στο παράθυρο. Είδα τον White να περνά προς τις αποσκευές.", "", false),
            new Dialogue("sofia", Npc.SOFIA, "Ποιον είδες στον διάδρομο;",
                    "Ο White πέρασε προς τις αποσκευές. Ο ελεγκτής τού ξεκλείδωσε την πόρτα.", "", false),
            new Dialogue("daniel", Npc.DANIEL, "Πότε είδες τελευταία φορά τον William White;",
                    "Τον είδα όταν επιβιβάστηκε. Ύστερα έμεινα στη θέση μου, διαβάζοντας.", "", false),
            new Dialogue("elena", Npc.ELENA, "Τι άκουσες μετά την αναχώρηση;",
                    "Μιλούσα στο τηλέφωνο κοντά στην πόρτα. Άκουσα κλειδιά, αλλά δεν είδα ποιος περνούσε.", "", false),
            new Dialogue("lukas", Npc.LUKAS, "Γιατί ήσουν στον διάδρομο;",
                    "Έψαχνα το εισιτήριό μου. Είδα φως στο βαγόνι αποσκευών όταν γύρισα στη θέση μου.", "", false),
            new Dialogue("thomas", Npc.THOMAS, "Ποιος είχε πρόσβαση στις αποσκευές;",
                    "Η πόρτα είναι κλειδωμένη. Σε αυτή τη διαδρομή δεν την άνοιξα για κανέναν.", "", false),
            new Dialogue("thomas-access", Npc.THOMAS, "Γιατί άνοιξες την πόρτα στον White;",
                    "Του άνοιξα για ένα φάρμακο που ξέχασε στη βαλίτσα του. Δεν το σημείωσα στο βιβλίο βάρδιας.",
                    "sofia", true));

    private final Set<String> collected = new LinkedHashSet<>();

    public record Question(String id, String npcId, String npc, String prompt, boolean requiresEvidence) {
    }

    public record Finding(String id, String npcId, String npc, String statement, boolean contradiction) {
    }

    private enum Npc {
        ADRIAN("adrian", "Bruce Blue"),
        SOFIA("sofia", "Clara Crimson"),
        DANIEL("daniel", "Vincent Violet"),
        ELENA("elena", "Greta Grey"),
        LUKAS("lukas", "Oliver Olive"),
        THOMAS("thomas", "Simon Silver");

        private final String id;
        private final String displayName;

        Npc(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }
    }

    private record Dialogue(String id, Npc npc, String prompt, String statement, String evidence, boolean contradiction) {
        Question question() {
            return new Question(id, npc.id, npc.displayName, prompt, !evidence.isEmpty());
        }

        Finding finding() {
            return new Finding(id, npc.id, npc.displayName, statement, contradiction);
        }
    }

    public List<Question> questions() {
        return DIALOGUES.stream().filter(dialogue -> hasEvidence(dialogue.evidence()))
                .map(Dialogue::question).toList();
    }

    public List<Finding> findings() {
        return DIALOGUES.stream().filter(dialogue -> collected.contains(dialogue.id()))
                .map(Dialogue::finding).toList();
    }

    public boolean ask(String id, String evidence) {
        for (Dialogue dialogue : DIALOGUES) {
            if (dialogue.id().equals(id) && dialogue.evidence().equals(evidence) && hasEvidence(evidence)) {
                collected.add(id);
                return true;
            }
        }
        return false;
    }

    private boolean hasEvidence(String id) {
        return id.isEmpty() || collected.contains(id);
    }
}
