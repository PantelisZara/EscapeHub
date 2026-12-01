package gr.escapehub.account;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        file = temporaryDirectory.resolve("accounts.tsv");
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

        String contents = Files.readString(file);
        assertThat(contents).contains(account.passwordHash()).doesNotContain(password);

        AccountRegistry reopened = new AccountRegistry(file);
        assertThat(reopened.findByUsername("KEEPER_1")).contains(account);
        assertThat(PasswordHasher.verify(password, account.passwordHash())).isTrue();
        assertThat(reopened.register("keeper_1", "OtherPass123").error()).isEqualTo(AccountRegistry.RegistrationError.DUPLICATE_USERNAME);
    }

    @Test
    void keepsRegistryUnchangedAfterFailedWrite() throws IOException {
        Files.createDirectory(file);

        assertThatThrownBy(() -> registry.register("Keeper", "Password123")).isInstanceOf(IOException.class);
        assertThat(registry.count()).isEqualTo(0);
        try (var entries = Files.list(temporaryDirectory)) {
            assertThat(entries.toList()).isEqualTo(List.of(file));
        }

        Files.delete(file);
        assertThat(registry.register("Keeper", "Password123").created()).isTrue();
        assertThat(new AccountRegistry(file).count()).isEqualTo(1);
    }

    @Test
    void refusesMalformedAccountFile() throws IOException {
        Files.writeString(file, "Keeper\tinvalid\t2026-11-25T21:00:00Z");
        assertThatThrownBy(() -> new AccountRegistry(file)).isInstanceOf(IOException.class);
    }

    @Test
    void allowsOnlyOneRegistrationUnderConcurrentRequestsForSameUsername() throws Exception {
        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<AccountRegistry.RegistrationResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String candidate = i % 2 == 0 ? "Keeper" : "keeper";
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return registry.register(candidate, "Password123");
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
