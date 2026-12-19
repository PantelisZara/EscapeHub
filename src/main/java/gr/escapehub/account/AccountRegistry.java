package gr.escapehub.account;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.sqlite.SQLiteConfig;

/**
 * Μητρώο λογαριασμών στην τοπική βάση SQLite.
 */
public final class AccountRegistry {
    public static final int MIN_USERNAME_LENGTH = 3;
    public static final int MAX_USERNAME_LENGTH = 24;
    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 32;

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_-]{"
            + MIN_USERNAME_LENGTH + "," + MAX_USERNAME_LENGTH + "}");
    private static final String UNKNOWN_ACCOUNT_HASH = PasswordHasher.hash("unused account password");
    private static final String INSERT_ACCOUNT =
            "INSERT INTO accounts (username, password_hash, created_at) VALUES (?, ?, ?)";
    private static final int SCHEMA_VERSION = 6;
    private static final int BUSY_TIMEOUT_MS = 5_000;

    private final String databaseUrl;

    public AccountRegistry(Path database) throws IOException {
        this(database, database.resolveSibling("accounts.tsv"));
    }

    public AccountRegistry(Path database, Path legacyFile) throws IOException {
        Path databasePath = database.toAbsolutePath().normalize();
        if (databasePath.equals(legacyFile.toAbsolutePath().normalize())) {
            throw new IOException("The SQLite database and legacy account file must use different paths");
        }
        Files.createDirectories(databasePath.getParent());
        databaseUrl = "jdbc:sqlite:" + databasePath.toUri().toASCIIString();
        initialize(legacyFile);
    }

    public RegistrationResult register(String username, String password) throws IOException {
        if (!isValidUsername(username)) {
            return new RegistrationResult(null, RegistrationError.INVALID_USERNAME);
        }
        if (!isValidPassword(password)) {
            return new RegistrationResult(null, RegistrationError.INVALID_PASSWORD);
        }
        if (findByUsername(username).isPresent()) {
            return new RegistrationResult(null, RegistrationError.DUPLICATE_USERNAME);
        }

        Account account = new Account(username, PasswordHasher.hash(password), Instant.now());
        try (Connection connection = open();
             PreparedStatement insert = connection.prepareStatement(INSERT_ACCOUNT + " ON CONFLICT(username) DO NOTHING")) {
            int added = insertAccount(insert, account);
            return added == 1 ? new RegistrationResult(account, null)
                    : new RegistrationResult(null, RegistrationError.DUPLICATE_USERNAME);
        } catch (SQLException failure) {
            throw new IOException("Account could not be saved", failure);
        }
    }

    public Optional<Account> findByUsername(String username) throws IOException {
        if (!isValidUsername(username)) {
            return Optional.empty();
        }
        try (Connection connection = open();
             PreparedStatement select = connection.prepareStatement(
                     "SELECT username, password_hash, created_at FROM accounts WHERE username = ?")) {
            select.setString(1, username);
            try (var row = select.executeQuery()) {
                return row.next() ? Optional.of(new Account(
                        row.getString(1), row.getString(2), Instant.parse(row.getString(3)))) : Optional.empty();
            }
        } catch (SQLException | DateTimeParseException failure) {
            throw new IOException("Account could not be read", failure);
        }
    }

    public Optional<Account> authenticate(String username, String password) throws IOException {
        if (!isValidPassword(password)) {
            return Optional.empty();
        }
        Optional<Account> account = findByUsername(username);
        String hash = account.map(Account::passwordHash).orElse(UNKNOWN_ACCOUNT_HASH);
        return PasswordHasher.verify(password, hash) ? account : Optional.empty();
    }

    public int count() throws IOException {
        try (Connection connection = open();
             var statement = connection.createStatement();
             var row = statement.executeQuery("SELECT count(*) FROM accounts")) {
            row.next();
            return row.getInt(1);
        } catch (SQLException failure) {
            throw new IOException("Accounts could not be counted", failure);
        }
    }

    Connection open() throws SQLException {
        var config = new SQLiteConfig();
        config.setBusyTimeout(BUSY_TIMEOUT_MS);
        config.enforceForeignKeys(true);
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        return DriverManager.getConnection(databaseUrl, config.toProperties());
    }

    private void initialize(Path legacyFile) throws IOException {
        try (Connection connection = open(); var statement = connection.createStatement()) {
            // Reserve the write transaction before reading the version so two startups cannot both import.
            connection.setAutoCommit(false);
            try {
                int version;
                try (var row = statement.executeQuery("PRAGMA user_version")) {
                    row.next();
                    version = row.getInt(1);
                }
                if (version == 0) {
                    statement.executeUpdate("""
                            CREATE TABLE accounts (
                                username TEXT NOT NULL PRIMARY KEY COLLATE NOCASE,
                                password_hash TEXT NOT NULL,
                                created_at TEXT NOT NULL
                            )
                            """);
                    importLegacyAccounts(connection, legacyFile);
                }
                if (version <= 1) {
                    statement.executeUpdate("""
                            CREATE TABLE teams (
                                code TEXT PRIMARY KEY NOT NULL,
                                name TEXT NOT NULL,
                                creator TEXT NOT NULL REFERENCES accounts(username)
                            )
                            """);
                    statement.executeUpdate("""
                            CREATE TABLE team_members (
                                team_code TEXT NOT NULL REFERENCES teams(code),
                                username TEXT COLLATE NOCASE NOT NULL REFERENCES accounts(username),
                                PRIMARY KEY (team_code, username)
                            )
                            """);
                }
                if (version == 2) {
                    // Keep one membership per account in databases from the earlier team preview.
                    statement.executeUpdate("""
                            DELETE FROM team_members WHERE rowid NOT IN (
                                SELECT min(rowid) FROM team_members GROUP BY username
                            )
                            """);
                    statement.executeUpdate("DELETE FROM teams WHERE code NOT IN (SELECT team_code FROM team_members)");
                    statement.executeUpdate("""
                            UPDATE teams SET creator = (
                                SELECT min(username) FROM team_members WHERE team_code = teams.code
                            ) WHERE NOT EXISTS (
                                SELECT 1 FROM team_members WHERE team_code = teams.code AND username = teams.creator
                            )
                            """);
                }
                if (version < 3) {
                    statement.executeUpdate("CREATE UNIQUE INDEX one_team_per_account ON team_members(username)");
                }
                if (version <= 3) {
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS team_shifts (
                                team_code TEXT PRIMARY KEY NOT NULL REFERENCES teams(code) ON DELETE CASCADE,
                                seat0_username TEXT COLLATE NOCASE REFERENCES accounts(username),
                                seat1_username TEXT COLLATE NOCASE REFERENCES accounts(username),
                                signal TEXT NOT NULL,
                                engine_steps INTEGER NOT NULL,
                                revision INTEGER NOT NULL,
                                archive_identified INTEGER NOT NULL,
                                archive_solved INTEGER NOT NULL,
                                radio_solved INTEGER NOT NULL,
                                lantern_confirmed0 INTEGER NOT NULL,
                                lantern_confirmed1 INTEGER NOT NULL,
                                elapsed_seconds INTEGER NOT NULL
                            )
                            """);
                }
                if (version < 5) {
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS alps_shifts (
                                scope TEXT PRIMARY KEY NOT NULL,
                                team_code TEXT REFERENCES teams(code) ON DELETE CASCADE,
                                snapshot TEXT NOT NULL
                            )
                            """);
                }
                if (version < 6) {
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS custom_missions (
                                code TEXT PRIMARY KEY NOT NULL,
                                owner TEXT NOT NULL COLLATE NOCASE REFERENCES accounts(username),
                                definition TEXT NOT NULL,
                                published INTEGER NOT NULL DEFAULT 0
                            )
                            """);
                    statement.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS custom_runs (
                                mission_code TEXT NOT NULL REFERENCES custom_missions(code) ON DELETE CASCADE,
                                scope TEXT NOT NULL,
                                team_code TEXT REFERENCES teams(code) ON DELETE CASCADE,
                                state TEXT NOT NULL,
                                PRIMARY KEY (mission_code, scope)
                            )
                            """);
                }
                if (version < SCHEMA_VERSION) {
                    statement.executeUpdate("PRAGMA user_version = " + SCHEMA_VERSION);
                } else if (version != SCHEMA_VERSION) {
                    throw new IOException("Unsupported account database schema version: " + version);
                }
                connection.commit();
            } catch (IOException | SQLException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IOException("Account database could not be initialized", failure);
        }
    }

    private static void importLegacyAccounts(Connection connection, Path legacyFile) throws IOException, SQLException {
        List<String> lines;
        try {
            lines = Files.readAllLines(legacyFile);
        } catch (NoSuchFileException missing) {
            return;
        }
        try (PreparedStatement insert = connection.prepareStatement(INSERT_ACCOUNT)) {
            for (String line : lines) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 3 || !isValidUsername(fields[0]) || !PasswordHasher.isEncodedHash(fields[1])) {
                    throw new IOException("Invalid legacy account file");
                }
                try {
                    insertAccount(insert, new Account(fields[0], fields[1], Instant.parse(fields[2])));
                } catch (DateTimeParseException malformed) {
                    throw new IOException("Invalid legacy account file");
                }
            }
        }
    }

    private static int insertAccount(PreparedStatement insert, Account account) throws SQLException {
        insert.setString(1, account.username());
        insert.setString(2, account.passwordHash());
        insert.setString(3, account.createdAt().toString());
        return insert.executeUpdate();
    }

    private static boolean isValidUsername(String username) {
        return username != null && USERNAME.matcher(username).matches();
    }

    private static boolean isValidPassword(String password) {
        if (password == null || password.isBlank()) {
            return false;
        }
        int length = password.codePointCount(0, password.length());
        return length >= MIN_PASSWORD_LENGTH && length <= MAX_PASSWORD_LENGTH
                && password.codePoints().noneMatch(Character::isISOControl);
    }

    public enum RegistrationError {
        INVALID_USERNAME,
        INVALID_PASSWORD,
        DUPLICATE_USERNAME
    }

    public record RegistrationResult(Account account, RegistrationError error) {
        public boolean created() {
            return account != null;
        }
    }
}
