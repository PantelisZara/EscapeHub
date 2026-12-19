package gr.escapehub.account;

import com.google.gson.Gson;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Αποθήκευση και επαναφόρτωση της προόδου βάρδιας ανά ομάδα.
 */
public final class ShiftStore {
    private final AccountRegistry accounts;
    private final CustomMissionStore custom;
    private final String missionCode;
    private static final Gson JSON = new Gson();

    public ShiftStore(AccountRegistry accounts) {
        this(accounts, null, "");
    }

    public ShiftStore(AccountRegistry accounts, CustomMissionStore custom, String missionCode) {
        this.accounts = accounts;
        this.custom = custom;
        this.missionCode = missionCode;
    }

    public Optional<SavedShift> find(String teamCode) throws IOException {
        if (custom != null) {
            return custom.checkpoint(missionCode, alpsScope(teamCode, false))
                    .map(state -> JSON.fromJson(state, SavedShift.class));
        }
        try (var connection = accounts.open();
             var select = connection.prepareStatement("""
                     SELECT team_code, seat0_username, seat1_username, signal, engine_steps, revision,
                            archive_identified, archive_solved, radio_solved,
                            lantern_confirmed0, lantern_confirmed1, elapsed_seconds
                     FROM team_shifts WHERE team_code = ?
                     """)) {
            select.setString(1, teamCode);
            try (var rows = select.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                return Optional.of(new SavedShift(
                        rows.getString(1),
                        rows.getString(2),
                        rows.getString(3),
                        rows.getString(4),
                        rows.getInt(5),
                        rows.getLong(6),
                        rows.getInt(7) != 0,
                        rows.getInt(8) != 0,
                        rows.getInt(9) != 0,
                        rows.getInt(10) != 0,
                        rows.getInt(11) != 0,
                        rows.getLong(12)));
            }
        } catch (SQLException failure) {
            throw new IOException("Shift progress could not be read", failure);
        }
    }

    public void save(SavedShift shift) throws IOException {
        if (custom != null) {
            custom.saveCheckpoint(missionCode, alpsScope(shift.teamCode(), false), shift.teamCode(), JSON.toJson(shift));
            return;
        }
        try (var connection = accounts.open();
             var upsert = connection.prepareStatement("""
                     INSERT INTO team_shifts (
                         team_code, seat0_username, seat1_username, signal, engine_steps, revision,
                         archive_identified, archive_solved, radio_solved,
                         lantern_confirmed0, lantern_confirmed1, elapsed_seconds
                     ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                     ON CONFLICT(team_code) DO UPDATE SET
                         seat0_username = excluded.seat0_username,
                         seat1_username = excluded.seat1_username,
                         signal = excluded.signal,
                         engine_steps = excluded.engine_steps,
                         revision = excluded.revision,
                         archive_identified = excluded.archive_identified,
                         archive_solved = excluded.archive_solved,
                         radio_solved = excluded.radio_solved,
                         lantern_confirmed0 = excluded.lantern_confirmed0,
                         lantern_confirmed1 = excluded.lantern_confirmed1,
                         elapsed_seconds = excluded.elapsed_seconds
                     """)) {
            upsert.setString(1, shift.teamCode());
            upsert.setString(2, shift.seat0Username());
            upsert.setString(3, shift.seat1Username());
            upsert.setString(4, shift.signal());
            upsert.setInt(5, shift.engineSteps());
            upsert.setLong(6, shift.revision());
            upsert.setInt(7, shift.archiveIdentified() ? 1 : 0);
            upsert.setInt(8, shift.archiveSolved() ? 1 : 0);
            upsert.setInt(9, shift.radioSolved() ? 1 : 0);
            upsert.setInt(10, shift.lanternConfirmed0() ? 1 : 0);
            upsert.setInt(11, shift.lanternConfirmed1() ? 1 : 0);
            upsert.setLong(12, shift.elapsedSeconds());
            upsert.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Shift progress could not be saved", failure);
        }
    }

    public void delete(String teamCode) throws IOException {
        if (custom != null) {
            custom.deleteCheckpoint(missionCode, alpsScope(teamCode, false));
            return;
        }
        try (var connection = accounts.open();
             var remove = connection.prepareStatement("DELETE FROM team_shifts WHERE team_code = ?")) {
            remove.setString(1, teamCode);
            remove.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Shift progress could not be deleted", failure);
        }
    }

    public Optional<String> findAlps(String owner, boolean solo) throws IOException {
        if (custom != null) {
            return custom.checkpoint(missionCode, alpsScope(owner, solo));
        }
        try (var connection = accounts.open();
             var select = connection.prepareStatement("SELECT snapshot FROM alps_shifts WHERE scope = ?")) {
            select.setString(1, alpsScope(owner, solo));
            try (var rows = select.executeQuery()) {
                return rows.next() ? Optional.of(rows.getString(1)) : Optional.empty();
            }
        } catch (SQLException failure) {
            throw new IOException("Alps progress could not be read", failure);
        }
    }

    public void saveAlps(String owner, boolean solo, String snapshot) throws IOException {
        if (custom != null) {
            custom.saveCheckpoint(missionCode, alpsScope(owner, solo), solo ? null : owner, snapshot);
            return;
        }
        try (var connection = accounts.open();
             var upsert = connection.prepareStatement("""
                     INSERT INTO alps_shifts(scope, team_code, snapshot) VALUES (?, ?, ?)
                     ON CONFLICT(scope) DO UPDATE SET snapshot = excluded.snapshot
                     """)) {
            upsert.setString(1, alpsScope(owner, solo));
            upsert.setString(2, solo ? null : owner);
            upsert.setString(3, snapshot);
            upsert.executeUpdate();
        } catch (SQLException failure) {
            throw new IOException("Alps progress could not be saved", failure);
        }
    }

    private static String alpsScope(String owner, boolean solo) {
        return (solo ? "solo:" : "team:") + owner;
    }

    public record SavedShift(
            String teamCode,
            String seat0Username,
            String seat1Username,
            String signal,
            int engineSteps,
            long revision,
            boolean archiveIdentified,
            boolean archiveSolved,
            boolean radioSolved,
            boolean lanternConfirmed0,
            boolean lanternConfirmed1,
            long elapsedSeconds) {

        public boolean hasProgress() {
            return engineSteps > 0 || archiveIdentified || archiveSolved || radioSolved
                    || lanternConfirmed0 || lanternConfirmed1;
        }

        public int findingsCount() {
            return (engineSteps == 4 ? 1 : 0) + (archiveSolved ? 1 : 0) + (radioSolved ? 1 : 0);
        }
    }
}
