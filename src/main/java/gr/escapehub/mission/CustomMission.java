package gr.escapehub.mission;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

public record CustomMission(String theme, String title, String description, String ending, List<Puzzle> puzzles,
                            TemplateSettings.Lighthouse lighthouse, TemplateSettings.Alps alps) {
    public CustomMission {
        if (theme == null || !Set.of("blank", "lighthouse", "alps").contains(theme) || !text(title, 80)
                || !text(description, 600) || !text(ending, 240) || puzzles == null
                || (lighthouse != null && (!theme.equals("lighthouse") || alps != null || !puzzles.isEmpty()))
                || (alps != null && (!theme.equals("alps") || !puzzles.isEmpty()))
                || (lighthouse == null && alps == null && (puzzles.size() < 2 || puzzles.size() > 4))
                || puzzles.stream().anyMatch(puzzle -> puzzle == null)) {
            throw new IllegalArgumentException("Invalid mission");
        }
        puzzles = List.copyOf(puzzles);
    }

    private static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.codePoints().noneMatch(character -> Character.isISOControl(character) && character != '\n');
    }

    private static boolean options(List<String> values, int min, int max) {
        return values != null && values.size() >= min && values.size() <= max
                && values.stream().allMatch(value -> text(value, 80))
                && new HashSet<>(values).size() == values.size();
    }

    private static List<Integer> order(String value, int max) {
        if (value == null || !value.matches("[1-6](,[1-6]){1,5}")) {
            throw new IllegalArgumentException("Invalid order");
        }
        List<Integer> result = new ArrayList<>();
        for (String item : value.split(",")) {
            int index = Integer.parseInt(item);
            if (index > max || result.contains(index)) {
                throw new IllegalArgumentException("Invalid option");
            }
            result.add(index);
        }
        return result;
    }

    public record Document(String title, List<String> fields) {
        public Document {
            if (!text(title, 80) || fields == null || fields.size() != 3
                    || fields.stream().anyMatch(value -> !text(value, 80))) {
                throw new IllegalArgumentException("Invalid document");
            }
            fields = List.copyOf(fields);
        }
    }

    public record Puzzle(String type, String title, String clue, String finding,
                         List<String> options, List<String> targets, String answer,
                         boolean split, String partnerClue, List<Document> documents) {
        public Puzzle {
            partnerClue = partnerClue == null ? "" : partnerClue.strip();
            documents = documents == null ? List.of() : documents;
            if (type == null || !text(title, 80) || !text(clue, 600) || !text(finding, 180)
                    || options == null || targets == null
                    || (!partnerClue.isEmpty() && !text(partnerClue, 600))
                    || (split && partnerClue.isEmpty() && !Set.of("morse", "documents").contains(type))
                    || (!type.equals("documents") && (!text(answer, 80) || !documents.isEmpty()))) {
                throw new IllegalArgumentException("Invalid puzzle");
            }
            if (!split) {
                partnerClue = "";
            }
            switch (type) {
                case "code", "lock", "morse" -> {
                    if (!options.isEmpty() || !targets.isEmpty()
                            || (type.equals("lock") && !answer.matches("[0-9]{4}"))
                            || (type.equals("morse") && !answer.matches("[0-9]{3,6}"))) {
                        throw new IllegalArgumentException("Invalid code puzzle");
                    }
                }
                case "sequence" -> {
                    if (!CustomMission.options(options, 2, 6) || !targets.isEmpty()) {
                        throw new IllegalArgumentException("Invalid sequence puzzle");
                    }
                    order(answer, options.size());
                }
                case "match" -> {
                    if (!CustomMission.options(options, 2, 4)
                            || !CustomMission.options(targets, options.size(), options.size())
                            || order(answer, targets.size()).size() != options.size()) {
                        throw new IllegalArgumentException("Invalid matching puzzle");
                    }
                }
                case "documents" -> {
                    if (!CustomMission.options(options, 3, 3) || !targets.isEmpty() || documents.size() != 4
                            || documents.stream().anyMatch(document -> document == null)
                            || documents.stream().map(Document::title).distinct().count() != 4) {
                        throw new IllegalArgumentException("Invalid documents puzzle");
                    }
                    var reference = documents.getFirst().fields();
                    int match = 0;
                    for (int i = 1; i < documents.size(); i++) {
                        if (documents.get(i).fields().equals(reference)) {
                            if (match != 0) {
                                throw new IllegalArgumentException("Only one document may match");
                            }
                            match = i;
                        }
                    }
                    if (match == 0) {
                        throw new IllegalArgumentException("A matching document is required");
                    }
                    answer = match + ":1,2,3";
                }
                default -> throw new IllegalArgumentException("Unknown puzzle type");
            }
            options = List.copyOf(options);
            targets = List.copyOf(targets);
            documents = List.copyOf(documents);
        }

        public boolean accepts(String submission) {
            if (submission == null || submission.length() > 80) {
                return false;
            }
            if (type.equals("code")) {
                return answer.strip().equalsIgnoreCase(submission.strip());
            }
            if (Set.of("lock", "morse", "documents").contains(type)) {
                return answer.equals(submission.strip());
            }
            try {
                var expected = order(answer, options.size());
                var supplied = order(submission, options.size());
                if (expected.size() != supplied.size()) {
                    return false;
                }
                if (type.equals("match")) {
                    return expected.equals(supplied);
                }
                var progress = new MissionProgress(List.of("sequence"));
                var puzzle = new SequentialPuzzle(progress, "sequence",
                        expected.stream().map(String::valueOf).toList(), finding);
                supplied.forEach(value -> puzzle.act(value.toString()));
                return progress.finalPuzzleAvailable();
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }

        public PublicPuzzle visible(boolean solved, String role, String solver, String partner) {
            boolean canSolve = role.equals("all") || role.equals("solve");
            boolean canHelp = role.equals("all") || role.equals("clue");
            return new PublicPuzzle(type, title, canSolve ? clue : "", canHelp ? partnerClue : "",
                    canSolve || (canHelp && type.equals("documents")) ? options : List.of(),
                    canSolve ? targets : List.of(),
                    canSolve && type.equals("sequence") ? order(answer, options.size()).size() : 0,
                    solved ? finding : "", role, solver, partner,
                    canSolve && type.equals("morse") ? RadioPuzzle.morse(answer) : "",
                    canHelp && type.equals("morse") ? RadioPuzzle.MORSE_DIGITS : List.of(),
                    canHelp && type.equals("documents") ? documents.getFirst() : null,
                    canSolve && type.equals("documents") ? documents.subList(1, documents.size()) : List.of());
        }
    }

    public record PublicPuzzle(String type, String title, String clue, String partnerClue, List<String> options,
                               List<String> targets, int count, String finding, String role, String solver,
                               String partner, String signal, List<String> morseKey, Document reference,
                               List<Document> documents) { }

    public boolean complete(Set<Integer> solved) {
        var progress = new MissionProgress(IntStream.range(0, puzzles.size()).mapToObj(String::valueOf).toList());
        solved.forEach(index -> progress.recordSolved(index.toString()));
        return progress.finalPuzzleAvailable();
    }
}
