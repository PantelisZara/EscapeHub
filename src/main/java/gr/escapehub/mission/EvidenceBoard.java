package gr.escapehub.mission;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record EvidenceBoard(Map<String, Position> cards, List<Connection> connections) {
    private static final String RICHARD = "richard-red";
    private static final String RESPONSIBILITY = "vera-responsibility";
    private static final String MOTIVE = "motive";
    private static final String ALIBI = "false-alibi";
    private static final String VINCENT = "person-vincent";
    private static final List<Note> RULES = List.of(
            new Note(RICHARD, "Richard Red", List.of(AlpsPuzzles.IDENTITY, AlpsInvestigation.WARRANT)),
            new Note(RESPONSIBILITY, "Ευθύνη για τον θάνατο της Vera",
                    List.of(RICHARD, AlpsInvestigation.RESPONSIBILITY)),
            new Note(MOTIVE, "Κίνητρο",
                    List.of(AlpsInvestigation.RESPONSIBILITY, AlpsInvestigation.OLD_STATEMENT, VINCENT)),
            new Note(ALIBI, "Ψεύτικο άλλοθι",
                    List.of("vincent", AlpsInvestigation.TRANSFER, AlpsInvestigation.FALSE_ALIBI)));
    private static final Note SUSPECT = new Note("main-suspect", "Κύριος ύποπτος: Vincent Violet",
            List.of(VINCENT, MOTIVE, ALIBI));
    private static final Connection VINCENT_ALIBI = new Connection(VINCENT, ALIBI);
    private static final Connection VINCENT_MOTIVE = new Connection(VINCENT, MOTIVE);
    private static final Connection MOTIVE_CONTEXT = new Connection(RESPONSIBILITY, MOTIVE);

    public EvidenceBoard {
        cards = Map.copyOf(cards);
        var allowed = new ArrayList<Connection>();
        for (Connection link : connections) {
            if (allowed(link) && !allowed.contains(link) && !closesTriangle(link, allowed)) {
                allowed.add(link);
            }
        }
        var endpoints = new HashSet<>(cards.keySet());
        deriveNotes(cards.keySet(), allowed).forEach(note -> endpoints.add(note.id()));
        // Threads to a conclusion disappear when its supporting evidence is disconnected.
        connections = allowed.stream()
                .filter(link -> endpoints.contains(link.first()) && endpoints.contains(link.second()))
                .toList();
    }

    public EvidenceBoard() {
        this(Map.of(), List.of());
    }

    public record Position(int x, int y) { }

    public record Connection(String first, String second) {
        public Connection {
            if (first.compareTo(second) > 0) {
                String originalFirst = first;
                first = second;
                second = originalFirst;
            }
        }
    }

    public record Note(String id, String label, List<String> anchors) {
        boolean includes(Connection link) {
            return anchors.contains(link.first()) && anchors.contains(link.second());
        }
    }

    public record Edit(int status, EvidenceBoard board) { }

    public List<Note> notes() {
        return deriveNotes(cards.keySet(), connections);
    }

    private static List<Note> deriveNotes(Set<String> pinned, List<Connection> links) {
        var endpoints = new HashSet<>(pinned);
        var derived = new ArrayList<Note>();
        for (Note note : RULES) {
            // With two or three distinct nodes, this many unique edges spans the rule.
            if (endpoints.containsAll(note.anchors())
                    && links.stream().filter(note::includes).count() >= note.anchors().size() - 1) {
                derived.add(note);
                endpoints.add(note.id());
            }
        }
        if (derived.size() == RULES.size() && links.contains(VINCENT_ALIBI)) {
            derived.add(SUSPECT);
        }
        return List.copyOf(derived);
    }

    public boolean readyForAccusation() {
        return notes().contains(SUSPECT);
    }

    private boolean present(String id) {
        return cards.containsKey(id) || notes().stream().anyMatch(note -> note.id().equals(id));
    }

    private static boolean allowed(Connection link) {
        return !link.first().equals(link.second()) && (VINCENT_ALIBI.equals(link) || VINCENT_MOTIVE.equals(link)
                || MOTIVE_CONTEXT.equals(link) || RULES.stream().anyMatch(rule -> rule.includes(link)));
    }

    private static boolean closesTriangle(Connection link, List<Connection> existing) {
        // Two edges already connect all three inputs of a conclusion.
        return RULES.stream().anyMatch(note -> note.anchors().size() == 3 && note.includes(link)
                && existing.stream().filter(note::includes).count() == 2);
    }

    public Edit edit(Map<String, String> form, Set<String> acquired) {
        String action = form.get("board");
        String id = form.getOrDefault("id", "");
        boolean threadAction = "link".equals(action) || "unlink".equals(action);
        if (threadAction ? !present(id) : !acquired.contains(id)) {
            return new Edit(422, this);
        }
        var updated = new LinkedHashMap<>(cards);
        switch (action) {
            case "pin", "move" -> {
                if (!form.keySet().equals(Set.of("board", "id", "x", "y"))) {
                    return new Edit(400, this);
                }
                boolean pinned = cards.containsKey(id);
                if (pinned != "move".equals(action)) {
                    return new Edit(409, this);
                }
                String x = form.get("x");
                String y = form.get("y");
                if (!x.matches("[0-9]{1,4}") || !y.matches("[0-9]{1,4}")) {
                    return new Edit(400, this);
                }
                var position = new Position(Integer.parseInt(x), Integer.parseInt(y));
                if (position.x() > 1000 || position.y() > 1000) {
                    return new Edit(400, this);
                }
                updated.put(id, position);
            }
            case "remove" -> {
                if (!form.keySet().equals(Set.of("board", "id"))) {
                    return new Edit(400, this);
                }
                if (updated.remove(id) == null) {
                    return new Edit(409, this);
                }
            }
            case "link", "unlink" -> {
                if (!form.keySet().equals(Set.of("board", "id", "other"))) {
                    return new Edit(400, this);
                }
                return changeThread(id, form.get("other"), "link".equals(action));
            }
            default -> {
                return new Edit(400, this);
            }
        }
        return new Edit(200, new EvidenceBoard(updated, connections));
    }

    private Edit changeThread(String first, String second, boolean adding) {
        if (first.equals(second) || !present(second)) {
            return new Edit(422, this);
        }
        var link = new Connection(first, second);
        if (!allowed(link)) {
            return new Edit(422, this);
        }
        var updated = new ArrayList<>(connections);
        boolean existed = updated.remove(link);
        if (existed == adding || adding && closesTriangle(link, updated)) {
            return new Edit(409, this);
        }
        if (adding) {
            updated.add(link);
        }
        return new Edit(200, new EvidenceBoard(cards, updated));
    }
}
