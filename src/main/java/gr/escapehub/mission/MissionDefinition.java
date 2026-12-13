package gr.escapehub.mission;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

public record MissionDefinition(String id, String title, int minPlayers, int maxPlayers, List<Path> paths) {
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9]*(?:-[a-z0-9]+)*");

    public MissionDefinition {
        paths = List.copyOf(paths);
        if (!ID.matcher(id).matches() || title.isBlank() || minPlayers < 1 || maxPlayers < minPlayers) {
            throw new IllegalArgumentException("Invalid mission metadata: " + id);
        }
        if (paths.stream().map(Path::id).distinct().count() != paths.size()) {
            throw new IllegalArgumentException("Duplicate path ID in mission: " + id);
        }
    }

    public boolean acceptsPlayerCount(int players) {
        return players >= minPlayers && players <= maxPlayers;
    }

    public static Map<String, MissionDefinition> loadCatalog(Reader source) throws IOException {
        Properties properties = new Properties();
        properties.load(source);
        Map<String, MissionDefinition> definitions = new HashMap<>();
        for (String value : required(properties, "missions").split(",", -1)) {
            String id = value.strip();
            if (definitions.containsKey(id)) {
                throw new IllegalArgumentException("Duplicate mission ID: " + id);
            }
            MissionDefinition definition = new MissionDefinition(id,
                    required(properties, id + ".title"),
                    Integer.parseInt(required(properties, id + ".minPlayers")),
                    Integer.parseInt(required(properties, id + ".maxPlayers")),
                    loadPaths(properties, id));
            definitions.put(id, definition);
        }
        if (!properties.isEmpty()) {
            throw new IllegalArgumentException("Unexpected mission catalog properties: " + properties.keySet());
        }
        return Map.copyOf(definitions);
    }

    private static List<Path> loadPaths(Properties properties, String missionId) {
        String paths = (String) properties.remove(missionId + ".paths");
        if (paths == null || paths.isBlank()) {
            return List.of();
        }
        List<Path> result = new ArrayList<>();
        for (String path : paths.split(",", -1)) {
            String[] parts = path.strip().split(":", -1);
            if (parts.length != 2 || !ID.matcher(parts[0]).matches()) {
                throw new IllegalArgumentException("Invalid path in mission: " + missionId);
            }
            result.add(new Path(parts[0], PuzzleType.valueOf(parts[1].toUpperCase(Locale.ROOT))));
        }
        return result;
    }

    private static String required(Properties properties, String key) {
        String value = (String) properties.remove(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing mission catalog property: " + key);
        }
        return value.strip();
    }

    public enum PuzzleType { ARCHIVE, SEQUENTIAL, RADIO, COMPARISON }

    public record Path(String id, PuzzleType type) { }
}
