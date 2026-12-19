package gr.escapehub.account;

import com.google.gson.Gson;
import gr.escapehub.mission.CustomMission;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

public final class CustomMissionStore {
    private static final Gson JSON = new Gson();
    private static final long RETRY_DELAY = 2000;
    private final AccountRegistry accounts;

    public CustomMissionStore(AccountRegistry accounts) {
        this.accounts = accounts;
    }

    public record Saved(String code, String owner, boolean published, CustomMission definition) { }

    public List<Saved> owned(String username) throws IOException {
        try (var connection = accounts.open();
             var select = connection.prepareStatement(
                     "SELECT code, owner, published, definition FROM custom_missions WHERE owner = ? ORDER BY rowid DESC")) {
            select.setString(1, username);
            var results = new ArrayList<Saved>();
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    results.add(new Saved(rows.getString(1), rows.getString(2), rows.getBoolean(3),
                            JSON.fromJson(rows.getString(4), CustomMission.class)));
                }
            }
            return List.copyOf(results);
        } catch (SQLException failure) {
            throw new IOException("Missions unavailable", failure);
        }
    }

    public String create(String username, CustomMission definition) throws IOException {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(java.util.Locale.ROOT);
        try (var connection = accounts.open();
             var insert = connection.prepareStatement(
                     "INSERT INTO custom_missions(code, owner, definition) VALUES (?, ?, ?)")) {
            insert.setString(1, code);
            insert.setString(2, username);
            insert.setString(3, JSON.toJson(definition));
            insert.executeUpdate();
            return code;
        } catch (SQLException failure) {
            throw new IOException("Mission could not be created", failure);
        }
    }

    public boolean update(String username, String code, CustomMission definition, boolean publish) throws IOException {
        try (var connection = accounts.open();
             var update = connection.prepareStatement(publish
                     ? "UPDATE custom_missions SET published = 1 WHERE code = ? AND owner = ? AND published = 0"
                     : "UPDATE custom_missions SET definition = ? WHERE code = ? AND owner = ? AND published = 0");
             var clear = connection.prepareStatement("DELETE FROM custom_runs WHERE mission_code = ?")) {
            connection.setAutoCommit(false);
            int next = 1;
            if (!publish) {
                update.setString(next++, JSON.toJson(definition));
            }
            update.setString(next++, code);
            update.setString(next, username);
            boolean changed = update.executeUpdate() == 1;
            if (changed) {
                // A revised or published draft starts without its earlier test progress.
                clear.setString(1, code);
                clear.executeUpdate();
            }
            connection.commit();
            return changed;
        } catch (SQLException failure) {
            throw new IOException("Mission could not be updated", failure);
        }
    }

    public boolean delete(String username, String code) throws IOException {
        try (var connection = accounts.open();
             var delete = connection.prepareStatement("DELETE FROM custom_missions WHERE code = ? AND owner = ?")) {
            delete.setString(1, code);
            delete.setString(2, username);
            return delete.executeUpdate() == 1;
        } catch (SQLException failure) {
            throw new IOException("Mission could not be deleted", failure);
        }
    }

    private static Saved find(Connection connection, String code) throws SQLException {
        try (var select = connection.prepareStatement(
                "SELECT owner, published, definition FROM custom_missions WHERE code = ?")) {
            select.setString(1, code);
            try (var row = select.executeQuery()) {
                return row.next() ? new Saved(code, row.getString(1), row.getBoolean(2),
                        JSON.fromJson(row.getString(3), CustomMission.class)) : null;
            }
        }
    }

    public Saved find(String code) throws IOException {
        try (var connection = accounts.open()) {
            return find(connection, code);
        } catch (SQLException failure) {
            throw new IOException("Mission unavailable", failure);
        }
    }

    Optional<String> checkpoint(String code, String scope) throws IOException {
        try (var connection = accounts.open();
             var select = connection.prepareStatement("SELECT state FROM custom_runs WHERE mission_code = ? AND scope = ?")) {
            select.setString(1, code);
            select.setString(2, scope);
            try (var row = select.executeQuery()) {
                return row.next() ? Optional.of(row.getString(1)) : Optional.empty();
            }
        } catch (SQLException failure) {
            throw new IOException("Mission checkpoint unavailable", failure);
        }
    }

    void saveCheckpoint(String code, String scope, String teamCode, String state) throws IOException {
        try (var connection = accounts.open()) {
            writeState(connection, code, scope, teamCode, state);
        } catch (SQLException failure) {
            throw new IOException("Mission checkpoint could not be saved", failure);
        }
    }

    void deleteCheckpoint(String code, String scope) throws IOException {
        try (var connection = accounts.open();
             var delete = connection.prepareStatement("DELETE FROM custom_runs WHERE mission_code = ? AND scope = ?")) {
            delete.setString(1, code);
            delete.setString(2, scope);
            delete.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Mission checkpoint could not be deleted", failure);
        }
    }

    private record Run(long startedAt, Set<Integer> solved, Map<Integer, Long> retries, Long completedAt) { }

    public record PlayResult(int status, Object state) { }

    public PlayResult play(String username, String code, String teamCode, List<String> members, boolean canStart,
                           String action, int puzzle, String answer) throws IOException {
        String scope = teamCode == null ? "solo:" + username : "team:" + teamCode;
        try (var connection = accounts.open()) {
            boolean writing = !action.equals("poll");
            if (writing) {
                connection.setAutoCommit(false);
            }
            var mission = find(connection, code);
            if (mission == null || !members.contains(username) || (!mission.published()
                    && !members.contains(mission.owner()))) {
                return new PlayResult(404, Map.of());
            }
            var definition = mission.definition();
            if (definition.lighthouse() != null || definition.alps() != null) {
                return new PlayResult(409, Map.of());
            }
            long now = System.currentTimeMillis();
            Run run = readRun(connection, code, scope);
            int status = 200;
            if (run == null) {
                if (!action.equals("start") || !canStart) {
                    return new PlayResult(409, Map.of());
                }
                run = new Run(now, Set.of(), Map.of(), null);
                writeRun(connection, code, scope, teamCode, run);
            } else if (action.equals("submit")) {
                if (puzzle < 0 || puzzle >= definition.puzzles().size()) {
                    return new PlayResult(400, Map.of());
                }
                var access = access(definition.puzzles().get(puzzle), puzzle, username, members);
                if (!run.solved().contains(puzzle) && run.completedAt() == null) {
                    if (!access.role().equals("all") && !access.role().equals("solve")) {
                        status = 403;
                    } else if (run.retries().getOrDefault(puzzle, 0L) > now) {
                        status = 429;
                    } else {
                        var solved = new HashSet<>(run.solved());
                        var retries = new HashMap<>(run.retries());
                        if (definition.puzzles().get(puzzle).accepts(answer)) {
                            solved.add(puzzle);
                            retries.remove(puzzle);
                        } else {
                            retries.put(puzzle, now + RETRY_DELAY);
                            status = 422;
                        }
                        run = new Run(run.startedAt(), solved, retries, definition.complete(solved) ? now : null);
                        writeRun(connection, code, scope, teamCode, run);
                    }
                }
            }
            if (writing) {
                connection.commit();
            }
            return new PlayResult(status, publicState(mission, run, username, members));
        } catch (SQLException failure) {
            throw new IOException("Mission progress unavailable", failure);
        }
    }

    private static Run readRun(Connection connection, String code, String scope) throws SQLException {
        try (var select = connection.prepareStatement(
                "SELECT state FROM custom_runs WHERE mission_code = ? AND scope = ?")) {
            select.setString(1, code);
            select.setString(2, scope);
            try (var row = select.executeQuery()) {
                return row.next() ? JSON.fromJson(row.getString(1), Run.class) : null;
            }
        }
    }

    private static void writeRun(Connection connection, String code, String scope, String teamCode, Run run)
            throws SQLException {
        writeState(connection, code, scope, teamCode, JSON.toJson(run));
    }

    private static void writeState(Connection connection, String code, String scope, String teamCode, String state)
            throws SQLException {
        try (var upsert = connection.prepareStatement("""
                INSERT INTO custom_runs(mission_code, scope, team_code, state) VALUES (?, ?, ?, ?)
                ON CONFLICT(mission_code, scope) DO UPDATE SET state = excluded.state
                """)) {
            upsert.setString(1, code);
            upsert.setString(2, scope);
            upsert.setString(3, teamCode);
            upsert.setString(4, state);
            upsert.executeUpdate();
        }
    }

    private record Access(String role, String solver, String partner) { }

    private static Access access(CustomMission.Puzzle puzzle, int index, String username, List<String> members) {
        if (!puzzle.split() || members.size() == 1) {
            return new Access("all", "", "");
        }
        int solverIndex = index % members.size();
        String solver = members.get(solverIndex);
        String partner = members.get((solverIndex + members.size() / 2) % members.size());
        String role = username.equals(solver) ? "solve" : username.equals(partner) ? "clue" : "observe";
        return new Access(role, solver, partner);
    }

    private static Object publicState(Saved mission, Run run, String username, List<String> members) {
        var definition = mission.definition();
        var puzzles = IntStream.range(0, definition.puzzles().size()).mapToObj(index -> {
            var puzzle = definition.puzzles().get(index);
            var access = access(puzzle, index, username, members);
            return puzzle.visible(run.solved().contains(index), access.role(), access.solver(), access.partner());
        }).toList();
        return new Game(mission.code(), definition.theme(), definition.title(), definition.description(), puzzles,
                run.solved(), run.retries(), run.completedAt() == null ? null
                        : Math.max(0, run.completedAt() - run.startedAt()) / 1000,
                run.completedAt() == null ? "" : definition.ending());
    }

    public record Game(String code, String theme, String title, String description,
                       List<CustomMission.PublicPuzzle> puzzles, Set<Integer> solved, Map<Integer, Long> retries,
                       Long durationSeconds, String ending) { }
}
