package gr.escapehub.mission;

import static org.assertj.core.api.Assertions.assertThat;

import gr.escapehub.mission.AlpsLobby.Role;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AlpsLobbyTest {
    private static final MissionDefinition ALPS = new MissionDefinition(
            "elvetikes-alpeis", "Οι Ελβετικές Άλπεις", 1, 4, List.of());

    @Test
    void aPlayerLeavingClearsTheRunAndReleasesTheirRole() {
        var lobby = new AlpsLobby();
        lobby.select("Ana", Role.DETECTIVE, ALPS);
        lobby.select("Manos", Role.ANALYST, ALPS);
        assertThat(lobby.start("Ana", ALPS)).isTrue();
        var originalRun = lobby.runIdentity();

        lobby.remove("Manos");

        assertThat(lobby.started()).isFalse();
        assertThat(lobby.rolesFor("Manos")).isEmpty();
        assertThat(lobby.select("Dana", Role.ANALYST, ALPS)).isTrue();
        assertThat(lobby.start("Ana", ALPS)).isTrue();
        assertThat(lobby.runIdentity()).isNotNull().isNotSameAs(originalRun);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4})
    void distributesAllFourRolesExactlyOnceAndKeepsPlayerChoices(int players) {
        var lobby = new AlpsLobby();
        for (int i = 0; i < players; i++) {
            assertThat(lobby.select("Player" + i, Role.values()[i], ALPS)).isTrue();
        }

        assertThat(lobby.start("Player0", ALPS)).isTrue();

        var all = new ArrayList<Role>();
        for (int i = 0; i < players; i++) {
            assertThat(lobby.rolesFor("Player" + i)).contains(Role.values()[i]);
            all.addAll(lobby.rolesFor("Player" + i));
        }
        assertThat(all).containsExactlyInAnyOrder(Role.values());
        assertThat(lobby.rolesFor("Other")).isEmpty();
        assertThat(lobby.select("Other", Role.FORENSICS, ALPS)).isFalse();
    }
}
