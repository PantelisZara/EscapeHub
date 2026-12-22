package gr.escapehub.mission;

import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Editable data for the two existing mission mechanisms. */
public final class TemplateSettings {
    private TemplateSettings() { }

    public static final List<String> CONTROLS = List.of(
            "open-valve", "prime-pump", "start-generator", "vent-line", "drain-tank", "close-breaker");
    public static final Lighthouse LIGHTHOUSE = new Lighthouse("", "240",
            List.of("open-valve", "prime-pump", "start-generator", "close-breaker"),
            List.of(3, 7, 2, 6, 1, 5, 8, 4));
    private static final List<String> ORIGINAL_NAMES = List.of("Bruce Blue", "Clara Crimson", "Greta Grey",
            "Oliver Olive", "Vincent Violet", "Simon Silver", "William White", "Richard Red", "Vera Violet");
    private static final String MEDICAL = "Άσθμα · Εισπνεόμενο φάρμακο";
    private static final String OTHER_MEDICAL = "Αλλεργία · Αντιισταμινικό";
    public static final Alps ALPS = new Alps(ORIGINAL_NAMES, "1971", "A-17", MEDICAL, OTHER_MEDICAL);

    public record Lighthouse(String signal, String power, List<String> sequence, List<Integer> positions) {
        public Lighthouse {
            if (signal == null || !signal.matches("[0-9]{0,3}") || (!signal.isEmpty()
                    && (signal.length() != 3 || signal.chars().distinct().count() != 3))
                    || power == null || !power.matches("[1-9][0-9]{0,3}") || sequence == null
                    || sequence.size() != 4 || new HashSet<>(sequence).size() != 4
                    || !CONTROLS.containsAll(sequence) || positions == null || positions.size() != 8
                    || !new HashSet<>(positions).equals(java.util.Set.of(1, 2, 3, 4, 5, 6, 7, 8))) {
                throw new IllegalArgumentException("Invalid lighthouse settings");
            }
            sequence = List.copyOf(sequence);
            positions = List.copyOf(positions);
        }

        public String manual() {
            var conditions = List.of("Μηδενική πίεση", "Χαμηλή στάθμη", "Σταθερή ροή", "Τάση σταθερή");
            return java.util.stream.IntStream.range(0, sequence.size()).mapToObj(index -> {
                String instruction = switch (sequence.get(index)) {
                    case "open-valve" -> "άνοιξε την παροχή";
                    case "prime-pump" -> "γέμισε την αντλία";
                    case "start-generator" -> "εκκίνησε τη γεννήτρια";
                    case "close-breaker" -> "κλείσε τον διακόπτη δικτύου";
                    case "vent-line" -> "άνοιξε την εξαέρωση";
                    case "drain-tank" -> "άδειασε τη δεξαμενή";
                    default -> throw new IllegalStateException("Unknown mechanism");
                };
                return conditions.get(index) + ": " + instruction + ".";
            }).collect(Collectors.joining(" "));
        }
    }

    public record Alps(List<String> names, String year, String bagTag, String medical, String otherMedical) {
        public Alps {
            medical = medical == null ? MEDICAL : medical;
            otherMedical = otherMedical == null ? OTHER_MEDICAL : otherMedical;
            if (names == null || names.size() != ORIGINAL_NAMES.size()
                    || names.stream().anyMatch(name -> name == null || name.length() > 40
                    || !name.matches("[\\p{L}-]+ [\\p{L}-]+"))
                    || names.stream().map(name -> name.split(" ")[0].toLowerCase(java.util.Locale.ROOT))
                    .distinct().count() != names.size()
                    || year == null || !year.matches("(19|20)[0-9]{2}")
                    || bagTag == null || !bagTag.matches("[A-Z]-[0-9]{2}")
                    || medical.isBlank() || medical.length() > 80
                    || otherMedical.isBlank() || otherMedical.length() > 80
                    || medical.strip().equalsIgnoreCase(otherMedical.strip())
                    || medical.codePoints().anyMatch(Character::isISOControl)
                    || otherMedical.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid Alps settings");
            }
            names = List.copyOf(names);
        }

        // Stable character and evidence IDs are kept in the game rules. Only displayed narrative is renamed.
        public String text(String original) {
            if (names.equals(ORIGINAL_NAMES)) {
                return original;
            }
            var words = new java.util.LinkedHashMap<String, String>();
            for (int i = 0; i < ORIGINAL_NAMES.size(); i++) {
                String before = ORIGINAL_NAMES.get(i);
                String after = names.get(i);
                words.put(before, after);
                if (i == 6) {
                    words.put("White", after.split(" ")[1]);
                } else {
                    words.put(before.split(" ")[0], after.split(" ")[0]);
                }
            }
            Pattern namesPattern = Pattern.compile("(?<![\\p{L}])(?:"
                    + words.keySet().stream().sorted(java.util.Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote).collect(Collectors.joining("|")) + ")(?![\\p{L}])");
            return namesPattern.matcher(original).replaceAll(match -> Matcher.quoteReplacement(words.get(match.group())));
        }

    }
}
