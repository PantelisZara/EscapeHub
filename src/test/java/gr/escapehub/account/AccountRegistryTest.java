package gr.escapehub.account;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountRegistryTest {
    @TempDir
    Path temporaryDirectory;
    private Path file;
    private AccountRegistry registry;

    @BeforeEach
    void openRegistry() throws IOException {
        file = temporaryDirectory.resolve("escapehub.db");
        registry = new AccountRegistry(file);
    }

    @Test
    void registersAccountWithSaltedPasswordHash() throws IOException {
        var first = registry.register("Thanos", "Secret123!");
        var second = registry.register("Manos", "Secret123!");

        assertThat(first.created()).isTrue();
        assertThat(first.error()).isNull();
        assertThat(first.account().username()).isEqualTo("Thanos");
        assertThat(first.account().passwordHash()).isNotEqualTo("Secret123!").startsWith("pbkdf2-sha256$600000$");
        assertThat(first.account().toString()).doesNotContain(first.account().passwordHash());
        assertThat(PasswordHasher.verify("Secret123!", first.account().passwordHash())).isTrue();
        assertThat(PasswordHasher.verify("WrongPass1!", first.account().passwordHash())).isFalse();
        assertThat(second.account().passwordHash()).isNotEqualTo(first.account().passwordHash());
        assertThat(registry.count()).isEqualTo(2);
        assertThat(registry.findByUsername("thanos")).contains(first.account());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Thanos", "thanos", "THANOS"})
    void rejectsDuplicateUsernamesRegardlessOfCase(String duplicate) throws IOException {
        registry.register("Thanos", "Password123");

        var result = registry.register(duplicate, "AnotherPass123");

        assertThat(result.created()).isFalse();
        assertThat(result.error()).isEqualTo(AccountRegistry.RegistrationError.DUPLICATE_USERNAME);
        assertThat(registry.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "ab", "a b", " Thanos ", "Θάνος", "user\nname", "user\tname",
            "aaaaaaaaaaaaaaaaaaaaaaaaa"})
    void rejectsInvalidUsernames(String username) throws IOException {
        var result = registry.register(username, "Password123");

        assertThat(result.created()).isFalse();
        assertThat(result.error()).isEqualTo(AccountRegistry.RegistrationError.INVALID_USERNAME);
        assertThat(registry.count()).isEqualTo(0);
    }

    @Test
    void rejectsNullUsernameOrPassword() throws IOException {
        assertThat(registry.register(null, "Password123").error()).isEqualTo(AccountRegistry.RegistrationError.INVALID_USERNAME);
        assertThat(registry.register("thanos", null).error()).isEqualTo(AccountRegistry.RegistrationError.INVALID_PASSWORD);
        assertThat(registry.count()).isEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "        ", "short7", "pass\nword", "pass\t1234"})
    void rejectsInvalidPasswords(String password) throws IOException {
        var result = registry.register("thanos", password);

        assertThat(result.created()).isFalse();
        assertThat(result.error()).isEqualTo(AccountRegistry.RegistrationError.INVALID_PASSWORD);
        assertThat(registry.count()).isEqualTo(0);
    }

    @Test
    void rejectsPasswordExceedingMaxLength() throws IOException {
        var result = registry.register("thanos", "a".repeat(AccountRegistry.MAX_PASSWORD_LENGTH + 1));

        assertThat(result.created()).isFalse();
        assertThat(result.error()).isEqualTo(AccountRegistry.RegistrationError.INVALID_PASSWORD);
    }

    @Test
    void rejectsMalformedStoredHashesWhenVerifying() {
        assertThat(PasswordHasher.verify("Password123", null)).isFalse();
        assertThat(PasswordHasher.verify("Password123", "plain")).isFalse();
        assertThat(PasswordHasher.verify("Password123", "pbkdf2-sha256$0$aa$bb")).isFalse();
        assertThat(PasswordHasher.verify("Password123", "pbkdf2-sha256$10$not-base64$bb")).isFalse();
        assertThat(PasswordHasher.verify(null, PasswordHasher.hash("Password123"))).isFalse();
    }

    @Test
    void reloadsAccountsAndRejectsDuplicatesAfterRestart() throws IOException {
        String password = "Κωδικός!123";
        Account account = registry.register("Keeper_1", password).account();

        assertThat(Files.readAllBytes(file)).startsWith("SQLite format 3".getBytes(StandardCharsets.US_ASCII));

        AccountRegistry reopened = new AccountRegistry(file);
        assertThat(reopened.findByUsername("KEEPER_1")).contains(account);
        assertThat(reopened.authenticate("KEEPER_1", password)).contains(account);
        assertThat(reopened.authenticate("KEEPER_1", "WrongPass123")).isEmpty();
        assertThat(reopened.register("keeper_1", "OtherPass123").error()).isEqualTo(AccountRegistry.RegistrationError.DUPLICATE_USERNAME);
    }

    @Test
    void keepsAccountsAfterStorageBecomesUnavailableAndRecovers() throws IOException {
        Account existing = registry.register("Keeper", "Password123").account();
        Path displaced = Files.move(file, temporaryDirectory.resolve("displaced.db"));
        Files.createDirectory(file);

        assertThatThrownBy(() -> registry.register("Second", "Password123")).isInstanceOf(IOException.class);

        Files.delete(file);
        Files.move(displaced, file);
        assertThat(registry.findByUsername("Keeper")).contains(existing);
        assertThat(registry.findByUsername("Second")).isEmpty();
        assertThat(registry.register("Second", "Password123").created()).isTrue();
    }

    @Test
    void importsLegacyAccountsOnceWithTheirOriginalPasswordsAndDates() throws IOException {
        Path legacy = temporaryDirectory.resolve("accounts.tsv");
        Path database = temporaryDirectory.resolve("migrated.db");
        Instant createdAt = Instant.parse("2026-11-25T21:00:00Z");
        Account existing = new Account("Keeper", PasswordHasher.hash("LegacyPassword123"), createdAt);
        String legacyContents = existing.username() + "\t" + existing.passwordHash() + "\t" + createdAt + "\n";
        Files.writeString(legacy, legacyContents);

        AccountRegistry imported = new AccountRegistry(database);

        assertThat(imported.authenticate("keeper", "LegacyPassword123")).contains(existing);
        assertThat(Files.readString(legacy)).isEqualTo(legacyContents);
        assertThat(imported.register("Second", "Password123").created()).isTrue();
        AccountRegistry reopened = new AccountRegistry(database);
        assertThat(reopened.count()).isEqualTo(2);
        assertThat(reopened.findByUsername("Keeper")).contains(existing);
    }

    @Test
    void rollsBackAnIncompleteImportAndCanRetry() throws IOException {
        Path legacy = temporaryDirectory.resolve("accounts.tsv");
        Path database = temporaryDirectory.resolve("migrated.db");
        String valid = "Keeper\t" + PasswordHasher.hash("LegacyPassword123") + "\t2026-11-25T21:00:00Z\n";
        String malformed = valid + "Second\tinvalid\t2026-11-25T21:00:00Z\n";
        Files.writeString(legacy, malformed);

        assertThatThrownBy(() -> new AccountRegistry(database)).isInstanceOf(IOException.class)
                .hasMessage("Invalid legacy account file");

        assertThat(Files.readString(legacy)).isEqualTo(malformed);
        Files.writeString(legacy, valid);
        AccountRegistry recovered = new AccountRegistry(database);
        assertThat(recovered.count()).isEqualTo(1);
        assertThat(recovered.authenticate("Keeper", "LegacyPassword123")).isPresent();
    }

    @Test
    void upgradesAnExistingAccountDatabaseAndPreservesLogin() throws Exception {
        Account existing = registry.register("Keeper", "Password123").account();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement()) {
            statement.executeUpdate("DROP TABLE team_members");
            statement.executeUpdate("DROP TABLE teams");
            statement.executeUpdate("PRAGMA user_version = 1");
        }

        AccountRegistry upgraded = new AccountRegistry(file);
        TeamRegistry teams = new TeamRegistry(upgraded);
        teams.create("North", "Keeper");

        assertThat(upgraded.authenticate("Keeper", "Password123")).contains(existing);
        assertThat(teams.forMember("Keeper")).map(TeamRegistry.Team::name).contains("North");
    }

    @Test
    void allowsOnlyOneRegistrationUnderConcurrentRequestsForSameUsername() throws Exception {
        int threads = 4;
        AccountRegistry otherRegistry = new AccountRegistry(file);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<AccountRegistry.RegistrationResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String candidate = i % 2 == 0 ? "Keeper" : "keeper";
                AccountRegistry writer = i % 2 == 0 ? registry : otherRegistry;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return writer.register(candidate, "Password123");
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            long created = 0;
            long duplicates = 0;
            for (var future : futures) {
                var result = future.get(5, TimeUnit.SECONDS);
                if (result.created()) {
                    created++;
                } else if (result.error() == AccountRegistry.RegistrationError.DUPLICATE_USERNAME) {
                    duplicates++;
                }
            }
            assertThat(created).isEqualTo(1);
            assertThat(duplicates).isEqualTo(threads - 1);
            assertThat(registry.count()).isEqualTo(1);
        }
    }
}
