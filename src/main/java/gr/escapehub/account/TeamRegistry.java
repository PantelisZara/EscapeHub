package gr.escapehub.account;

import java.io.IOException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

public final class TeamRegistry {
    private final AccountRegistry accounts;
    private final SecureRandom random = new SecureRandom();

    public TeamRegistry(AccountRegistry accounts) {
        this.accounts = accounts;
    }

    public void create(String name, String username) throws IOException {
        byte[] codeBytes = new byte[6];
        try (var connection = accounts.open();
             var team = connection.prepareStatement("""
                     INSERT INTO teams (code, name, creator) VALUES (?, ?, ?)
                     ON CONFLICT(code) DO NOTHING
                     """);
             var member = connection.prepareStatement(
                     "INSERT INTO team_members (team_code, username) VALUES (?, ?)")) {
            connection.setAutoCommit(false);
            String code;
            do {
                random.nextBytes(codeBytes);
                code = HexFormat.of().withUpperCase().formatHex(codeBytes);
                team.setString(1, code);
                team.setString(2, name);
                team.setString(3, username);
            } while (team.executeUpdate() == 0);
            member.setString(1, code);
            member.setString(2, username);
            member.executeUpdate();
            connection.commit();
        } catch (SQLException failure) {
            throw new IOException("Team could not be created", failure);
        }
    }

    public boolean join(String code, String username) throws IOException {
        try (var connection = accounts.open();
             var insert = connection.prepareStatement("""
                     INSERT INTO team_members (team_code, username)
                     SELECT code, ? FROM teams WHERE code = ?
                     ON CONFLICT(team_code, username) DO NOTHING
                     """);
             var membership = connection.prepareStatement(
                     "SELECT 1 FROM team_members WHERE team_code = ? AND username = ?")) {
            insert.setString(1, username);
            insert.setString(2, code);
            if (insert.executeUpdate() == 1) {
                return true;
            }
            membership.setString(1, code);
            membership.setString(2, username);
            try (var rows = membership.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException failure) {
            throw new IOException("Team membership could not be saved", failure);
        }
    }

    public Optional<Team> forMember(String username) throws IOException {
        try (var connection = accounts.open();
             var select = connection.prepareStatement("""
                     SELECT t.code, t.name, t.creator
                     FROM teams t JOIN team_members m ON m.team_code = t.code
                     WHERE m.username = ?
                     """)) {
            select.setString(1, username);
            try (var rows = select.executeQuery()) {
                return rows.next() ? Optional.of(new Team(rows.getString(1), rows.getString(2), rows.getString(3)))
                        : Optional.empty();
            }
        } catch (SQLException failure) {
            throw new IOException("Teams could not be read", failure);
        }
    }

    public List<String> members(String code) throws IOException {
        try (var connection = accounts.open();
             var select = connection.prepareStatement(
                     "SELECT username FROM team_members WHERE team_code = ? ORDER BY username COLLATE NOCASE")) {
            select.setString(1, code);
            var members = new ArrayList<String>();
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    members.add(rows.getString(1));
                }
            }
            return List.copyOf(members);
        } catch (SQLException failure) {
            throw new IOException("Team members unavailable", failure);
        }
    }

    public int memberCount(String code) throws IOException {
        try (var connection = accounts.open();
             var select = connection.prepareStatement("SELECT count(*) FROM team_members WHERE team_code = ?")) {
            select.setString(1, code);
            try (var rows = select.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        } catch (SQLException failure) {
            throw new IOException("Team members could not be counted", failure);
        }
    }

    public void deleteTeam(String code) throws IOException {
        try (var connection = accounts.open();
             var removeMembers = connection.prepareStatement("DELETE FROM team_members WHERE team_code = ?");
             var removeTeam = connection.prepareStatement("DELETE FROM teams WHERE code = ?")) {
            connection.setAutoCommit(false);
            removeMembers.setString(1, code);
            removeMembers.executeUpdate();
            removeTeam.setString(1, code);
            removeTeam.executeUpdate();
            connection.commit();
        } catch (SQLException failure) {
            throw new IOException("Team could not be deleted", failure);
        }
    }

    public void leave(Team team, String username) throws IOException {
        try (var connection = accounts.open();
             var remove = connection.prepareStatement("DELETE FROM team_members WHERE username = ?");
             var clearSeat0 = connection.prepareStatement(
                     "UPDATE team_shifts SET seat0_username = NULL, lantern_confirmed0 = 0"
                             + " WHERE team_code = ? AND seat0_username = ?");
             var clearSeat1 = connection.prepareStatement(
                     "UPDATE team_shifts SET seat1_username = NULL, lantern_confirmed1 = 0"
                             + " WHERE team_code = ? AND seat1_username = ?");
             var clearCustomSeat0 = connection.prepareStatement("""
                     UPDATE custom_runs SET state = json_set(state, '$.seat0Username', NULL, '$.lanternConfirmed0', json('false'))
                     WHERE team_code = ? AND json_extract(state, '$.seat0Username') = ?
                     """);
             var clearCustomSeat1 = connection.prepareStatement("""
                     UPDATE custom_runs SET state = json_set(state, '$.seat1Username', NULL, '$.lanternConfirmed1', json('false'))
                     WHERE team_code = ? AND json_extract(state, '$.seat1Username') = ?
                     """);
             var deleteEmpty = connection.prepareStatement("""
                     DELETE FROM teams WHERE code = ?
                     AND NOT EXISTS (SELECT 1 FROM team_members WHERE team_code = teams.code)
                     """);
             var transfer = connection.prepareStatement("""
                     UPDATE teams SET creator = (
                         SELECT min(username) FROM team_members WHERE team_code = teams.code
                     ) WHERE code = ? AND creator = ?
                     """)) {
            connection.setAutoCommit(false);
            remove.setString(1, username);
            remove.executeUpdate();
            clearSeat0.setString(1, team.code());
            clearSeat0.setString(2, username);
            clearSeat0.executeUpdate();
            clearSeat1.setString(1, team.code());
            clearSeat1.setString(2, username);
            clearSeat1.executeUpdate();
            clearCustomSeat0.setString(1, team.code());
            clearCustomSeat0.setString(2, username);
            clearCustomSeat0.executeUpdate();
            clearCustomSeat1.setString(1, team.code());
            clearCustomSeat1.setString(2, username);
            clearCustomSeat1.executeUpdate();
            deleteEmpty.setString(1, team.code());
            deleteEmpty.executeUpdate();
            transfer.setString(1, team.code());
            transfer.setString(2, username);
            transfer.executeUpdate();
            connection.commit();
        } catch (SQLException failure) {
            throw new IOException("Team could not be left", failure);
        }
    }

    public record Team(String code, String name, String creator) { }
}
