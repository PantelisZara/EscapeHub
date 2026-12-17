package gr.escapehub.mission;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AlpsLobby {
    public enum Role {
        DETECTIVE, INTERROGATOR, ANALYST, FORENSICS
    }

    // The server holds its team lock when reading or updating a lobby.
    private final Map<String, Role> choices = new LinkedHashMap<>();
    private final AlpsInvestigation investigation;
    private Map<String, List<Role>> assignedRoles = Map.of();

    public AlpsLobby() {
        this(new AlpsInvestigation());
    }

    public AlpsLobby(AlpsInvestigation investigation) {
        this.investigation = investigation;
    }

    public AlpsInvestigation investigation() {
        return investigation;
    }

    public boolean select(String username, Role role, MissionDefinition mission) {
        if (started() || (!choices.containsKey(username) && choices.size() >= mission.maxPlayers())
                || (choices.containsValue(role) && choices.get(username) != role)) {
            return false;
        }
        choices.put(username, role);
        return true;
    }

    public boolean canStart(String host, MissionDefinition mission) {
        return !started() && choices.containsKey(host) && choices.size() >= 2
                && mission.acceptsPlayerCount(choices.size());
    }

    public boolean start(String host, MissionDefinition mission) {
        if (!canStart(host, mission)) {
            return false;
        }
        Map<String, List<Role>> assignments = new LinkedHashMap<>();
        choices.forEach((username, role) -> assignments.put(username, new ArrayList<>(List.of(role))));
        var players = List.copyOf(assignments.values());
        int next = 0;
        for (Role role : Role.values()) {
            if (!choices.containsValue(role)) {
                players.get(next++ % players.size()).add(role);
            }
        }
        assignments.replaceAll((username, roles) -> List.copyOf(roles));
        assignedRoles = Map.copyOf(assignments);
        return true;
    }

    public Map<String, Role> choices() {
        return Map.copyOf(choices);
    }

    public Object runIdentity() {
        return assignedRoles;
    }

    public boolean started() {
        return !assignedRoles.isEmpty();
    }

    public List<Role> rolesFor(String username) {
        return assignedRoles.getOrDefault(username, List.of());
    }

    public boolean remove(String username) {
        if (choices.remove(username) != null) {
            assignedRoles = Map.of();
        }
        return choices.isEmpty();
    }
}
