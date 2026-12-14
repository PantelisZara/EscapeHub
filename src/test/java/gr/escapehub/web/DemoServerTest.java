package gr.escapehub.web;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class DemoServerTest {
    private static final String ENGINE = "/api/engine-room";
    private static final String ROOM = "/api/room";
    private static final String LANTERN = "/api/lantern";
    private static final String ACCOUNTS = "/api/accounts";
    private static final Pattern COMPLETION =
            Pattern.compile("\"completion\":\\{\"completedAt\":\"([^\"]+)\",\"durationSeconds\":(\\d+)\\}");
    @TempDir
    Path temporaryDirectory;
    private DemoServer server;
    private HttpClient player;

    @BeforeEach
    void start() throws IOException {
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        player = newPlayer();
    }

    @AfterEach
    void stop() {
        player.close();
        server.close();
    }

    private HttpClient newPlayer() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(3)).build();
    }

    private HttpResponse<String> get(HttpClient client, String path) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(server.url() + path)).timeout(Duration.ofSeconds(3))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest formRequest(String path, String form) {
        return HttpRequest.newBuilder(URI.create(server.url() + path))
                .timeout(Duration.ofSeconds(3)).header("Origin", server.url())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
    }

    private HttpResponse<String> post(HttpClient client, String path, String form) throws Exception {
        return client.send(formRequest(path, form), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> act(HttpClient client, String action, int revision) throws Exception {
        return post(client, ENGINE, "action=" + action + "&revision=" + revision);
    }

    private void signIn(HttpClient client, String username) throws Exception {
        String credentials = "username=" + username + "&password=Password123";
        assertThat(post(client, ACCOUNTS, credentials).statusCode()).isIn(201, 409);
        assertThat(post(client, "/login", credentials + "&next=").statusCode()).isEqualTo(303);
    }

    private HttpResponse<String> enter(HttpClient client, String username, String code) throws Exception {
        signIn(client, username);
        String teamForm = code.isEmpty() ? "name=Watch" : "code=" + code;
        assertThat(post(client, "/teams", teamForm).statusCode()).isEqualTo(303);
        return post(client, ROOM, "start=yes");
    }

    private String inviteCode(HttpClient owner) throws Exception {
        var match = Pattern.compile("<code>([0-9A-F]{12})</code>").matcher(get(owner, "/teams").body());
        assertThat(match.find()).isTrue();
        return match.group(1);
    }

    private static void assertProgress(HttpResponse<String> response, int steps, boolean solved) {
        assertThat(response.body()).contains("\"steps\":" + steps + ",\"solved\":" + solved
                + ",\"power\":" + (solved ? "240" : "null"));
    }

    @Test
    void protectsAlpsRolesAndRejectsSimultaneousClaimsForTheSameRole() throws Exception {
        assertThat(get(player, "/alps").headers().firstValue("Location")).contains("/login");
        signIn(player, "Ana");
        assertThat(post(player, "/alps", "role=DETECTIVE").statusCode()).isEqualTo(403);
        assertThat(get(player, "/alps?solo").body()).doesNotContain("Ρόλοι:", "train-carriages");
        assertThat(post(player, "/alps", "mode=solo").headers().firstValue("Location")).contains("/alps?solo");
        assertThat(get(player, "/alps?solo").body()).contains(
                "Ρόλοι:", "Ντετέκτιβ", "Ανακριτής", "Αναλυτής", "Αρχειοθέτης",
                "train-carriages", "/alps-train.mp4");
        assertThat(post(player, "/teams", "name=Watch").statusCode()).isEqualTo(303);
        assertThat(get(player, "/teams").body()).contains("href=\"/\">Αποστολές</a>");
        try (HttpClient partner = newPlayer(); HttpClient outsider = newPlayer()) {
            signIn(partner, "Manos");
            signIn(outsider, "Other");
            assertThat(post(partner, "/teams", "code=" + inviteCode(player)).statusCode()).isEqualTo(303);
            assertThat(get(outsider, "/alps").body()).doesNotContain("Watch");
            assertThat(get(outsider, "/alps?solo").body()).doesNotContain("Ρόλοι:");
            assertThat(post(partner, "/alps", "mode=team").statusCode()).isEqualTo(403);
            assertThat(post(player, "/alps", "mode=team").statusCode()).isEqualTo(409);

            var claim = formRequest("/alps", "role=DETECTIVE");
            var first = player.sendAsync(claim, HttpResponse.BodyHandlers.ofString());
            var second = partner.sendAsync(claim, HttpResponse.BodyHandlers.ofString());
            int firstStatus = first.get().statusCode();
            assertThat(List.of(firstStatus, second.get().statusCode())).containsExactlyInAnyOrder(303, 409);

            HttpClient remaining = firstStatus == 409 ? player : partner;
            assertThat(post(remaining, "/alps", "role=ANALYST").statusCode()).isEqualTo(303);
            assertThat(post(player, "/alps", "mode=team").statusCode()).isEqualTo(303);
            assertThat(get(partner, "/alps").body()).contains("Ρόλοι:", "train-carriages");
            assertThat(post(outsider, "/alps", "mode=team").statusCode()).isEqualTo(403);
        }
    }

    @Test
    void soloInterrogationReleasesOnlyValidatedFindingsAndRequiresCollectedEvidence() throws Exception {
        String route = "/api/alps/interrogation?solo";
        assertThat(get(player, route).statusCode()).isEqualTo(401);
        signIn(player, "Ana");
        assertThat(get(player, route).statusCode()).isEqualTo(403);
        post(player, "/alps", "mode=solo");

        assertThat(get(player, route).body()).contains("Bruce Blue", "Clara Crimson", "Vincent Violet",
                "Greta Grey", "Oliver Olive", "Simon Silver", "Πότε είδες τελευταία φορά τον William White;",
                "\"findings\":[]")
                .doesNotContain("\"id\":\"simon-access\"", "φάρμακο", "\"statement\":", "\"contradiction\":");
        assertThat(post(player, route, "question=simon-access&evidence=clara&revision=0").statusCode()).isEqualTo(400);
        assertThat(post(player, route, "question=unknown&revision=0").statusCode()).isEqualTo(400);

        assertThat(post(player, route, "question=bruce&revision=0").body())
                .contains("Είδα τον White να περνά προς τις αποσκευές.")
                .doesNotContain("\"id\":\"simon-access\"");
        assertThat(post(player, route, "question=simon&revision=0").statusCode()).isEqualTo(200);
        assertThat(post(player, route, "question=clara&revision=0").body())
                .contains("Τι απαντάς στη μαρτυρία για την πόρτα των αποσκευών;",
                        "Ο White πέρασε προς τις αποσκευές. Ο ελεγκτής τού ξεκλείδωσε την πόρτα.")
                .doesNotContain("φάρμακο");
        assertThat(post(player, route, "question=simon-access&evidence=unknown&revision=0").statusCode()).isEqualTo(400);
        assertThat(post(player, route, "question=simon-access&revision=0").statusCode()).isEqualTo(400);

        assertThat(post(player, route, "question=simon-access&evidence=bruce&revision=0").body())
                .contains("Η κατάθεση αυτή δεν λέει ποιος ξεκλείδωσε την πόρτα.").doesNotContain("φάρμακο");
        assertThat(post(player, route, "question=simon-access&evidence=clara&revision=0").statusCode()).isEqualTo(409);
        assertThat(post(player, route, "question=simon-access&action=reconsider&revision=1").statusCode())
                .isEqualTo(200);
        assertThat(post(player, route, "question=simon-access&evidence=clara&revision=2").body())
                .contains("φάρμακο").containsOnlyOnce("\"contradiction\":true").contains("\"id\":\"simon-access\",\"npcId\":\"simon\",\"npc\":\"Simon Silver\"",
                        "\"id\":\"clara\",\"npcId\":\"clara\",\"npc\":\"Clara Crimson\"");
    }

    @Test
    void neutralQuestionNeedsReconsiderationAndCannotBeReplayedAgainstAnotherChoice() throws Exception {
        String route = "/api/alps/interrogation?solo";
        signIn(player, "Ana");
        post(player, "/alps", "mode=solo");

        assertThat(get(player, route).body()).contains("bruce-sightline", "bruce-door", "clara-conversation", "clara-unlock");
        assertThat(post(player, route, "question=bruce-door&revision=0").body())
                .contains("Από τη θέση μου έβλεπα τον διάδρομο, αλλά όχι την πόρτα των αποσκευών.", "\"findings\":[]", "\"blocked\":true");
        assertThat(post(player, route, "question=bruce&revision=0").statusCode()).isEqualTo(409);
        assertThat(post(player, route, "question=bruce&revision=1").statusCode()).isEqualTo(409);
        assertThat(post(player, route, "question=bruce&action=reconsider&revision=1").statusCode()).isEqualTo(200);
        assertThat(post(player, route, "question=bruce&revision=2").body())
                .containsOnlyOnce("\"contradiction\":false");
        assertThat(post(player, route, "question=bruce&revision=2").statusCode()).isEqualTo(409);

        var first = player.sendAsync(formRequest(route, "question=clara&revision=0"),
                HttpResponse.BodyHandlers.ofString());
        var second = player.sendAsync(formRequest(route, "question=clara&revision=0"),
                HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(first.get().statusCode(), second.get().statusCode())).containsExactlyInAnyOrder(200, 409);
        assertThat(get(player, route).body())
                .containsPattern("\"id\":\"bruce-door\"[^}]*\"asked\":true")
                .containsOnlyOnce("\"statement\":\"Ο White πέρασε");

    }

    @Test
    void equivalentQuestionsAwardTheSameStableFindingAndKeepItsSourcePrivateUntilAnswered() throws Exception {
        String route = "/api/alps/interrogation?solo";
        signIn(player, "Ana");
        post(player, "/alps", "mode=solo");

        assertThat(get(player, route).body()).doesNotContain("\"findingId\":\"clara\"");
        assertThat(post(player, route, "question=clara-unlock&revision=0").body())
                .contains("Είδα τον ελεγκτή να ξεκλειδώνει την πόρτα για τον White.",
                        "\"findingId\":\"clara\"")
                .containsOnlyOnce("\"contradiction\":false");
        assertThat(post(player, route, "question=clara&revision=1").statusCode()).isEqualTo(409);

        post(player, route, "question=simon-access-control&revision=0");
        assertThat(post(player, route, "question=simon-access&evidence=clara&revision=0").body())
                .containsOnlyOnce("\"contradiction\":true");
    }

    @Test
    void cooperativeInterrogationSharesFindingsButOnlyTheInterrogatorCanAsk() throws Exception {
        String route = "/api/alps/interrogation";
        signIn(player, "Ana");
        post(player, "/teams", "name=Watch");
        try (HttpClient partner = newPlayer(); HttpClient outsider = newPlayer()) {
            signIn(partner, "Manos");
            signIn(outsider, "Other");
            post(partner, "/teams", "code=" + inviteCode(player));
            post(player, "/alps", "role=INTERROGATOR");
            post(partner, "/alps", "role=DETECTIVE");
            assertThat(get(player, route).statusCode()).isEqualTo(403);
            assertThat(post(player, "/alps", "mode=team").statusCode()).isEqualTo(303);

            assertThat(post(partner, route, "question=clara&revision=0").statusCode()).isEqualTo(403);
            assertThat(post(player, route, "question=clara&revision=0").statusCode()).isEqualTo(200);
            assertThat(get(partner, route).body()).contains("\"canAsk\":false", "\"questions\":[]", "Ο White πέρασε προς τις αποσκευές.")
                    .doesNotContain("\"id\":\"simon-access\"", "φάρμακο");
            assertThat(get(outsider, route).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void soloPhysicalEvidenceCanBeCollectedLuggageFirst() throws Exception {
        String route = "/api/alps/interrogation?solo";
        signIn(player, "Ana");
        post(player, "/alps", "mode=solo");

        assertThat(get(player, route).body()).contains("Η Επιθεώρηση θέλει ανοιχτή βάση", "Το καπάκι ανοίγει όταν ο δίσκος βγει μέχρι τέρμα")
                .doesNotContain("Richard Red", "Vera Violet");
        assertThat(post(player, route, "puzzle=identity&record=B-14&passenger=birth&archive=birth").statusCode())
                .isEqualTo(422);
        String fields = "&passenger=birth,mark,seal&archive=birth,mark,seal";
        assertThat(post(player, route, "puzzle=identity&record=A-09" + fields).statusCode()).isEqualTo(422);
        assertThat(post(player, route, "puzzle=identity&record=unknown" + fields).statusCode()).isEqualTo(400);
        assertThat(post(player, route, move("inspect", 0)).body())
                .contains("Ο επιλογέας δεν γυρίζει με διπλωμένη βάση.");
        assertThat(post(player, route, move("brace", 0)).statusCode()).isEqualTo(200);
        assertThat(post(player, route, move("lift", 1)).statusCode()).isEqualTo(422);
        assertThat(get(player, route).body()).contains("\"luggageState\":\"SUPPORTED\"").doesNotContain("Vera Violet");
        assertThat(post(player, route, move("fold", 1)).body()).contains("\"luggageState\":\"TRANSIT\"");
        assertThat(post(player, route, move("brace", 2)).statusCode()).isEqualTo(200);
        assertThat(post(player, route, move("inspect", 3)).statusCode()).isEqualTo(200);
        assertThat(post(player, route, move("transport", 4)).body()).contains("\"luggageState\":\"SUPPORTED\"");
        assertThat(post(player, route, move("inspect", 5)).statusCode()).isEqualTo(200);
        assertThat(post(player, route, move("slide", 6)).statusCode()).isEqualTo(200);
        assertThat(post(player, route, move("lift", 7)).body())
                .contains("Vera Violet", "Δελτίο συμβάντος Κ-17", "Απόδειξη παραλαβής φακέλου")
                .doesNotContain("Richard Red", "αδελφός της", "απέκρυψε την ευθύνη");
        assertThat(post(player, route, "puzzle=identity&record=B-14" + fields).statusCode()).isEqualTo(200);
        assertThat(post(player, route, "puzzle=identity&record=B-14" + fields).statusCode()).isEqualTo(409);
        assertThat(get(player, route).body()).contains("Richard Red")
                .doesNotContain("αδελφός της", "απέκρυψε την ευθύνη")
                .containsOnlyOnce("\"id\":\"passenger-identity\"").containsOnlyOnce("\"id\":\"luggage-record\"")
                .containsOnlyOnce("\"id\":\"luggage-transfer-slip\"");
    }

    @Test
    void cooperativePhysicalEvidenceRequiresDistinctPlayersAcrossSupportedTeamSizes() throws Exception {
        String route = "/api/alps/interrogation";
        for (int size = 2; size <= 4; size++) {
            try (HttpClient host = newPlayer(); HttpClient reader = newPlayer();
                 HttpClient third = newPlayer(); HttpClient fourth = newPlayer()) {
                signIn(host, "Host" + size);
                signIn(reader, "Reader" + size);
                post(host, "/teams", "name=Watch" + size);
                String invite = "code=" + inviteCode(host);
                post(reader, "/teams", invite);
                post(host, "/alps", "role=INTERROGATOR");
                post(reader, "/alps", "role=DETECTIVE");
                if (size >= 3) {
                    signIn(third, "Third" + size);
                    post(third, "/teams", invite);
                    post(third, "/alps", "role=ANALYST");
                }
                if (size == 4) {
                    signIn(fourth, "Fourth" + size);
                    post(fourth, "/teams", invite);
                    post(fourth, "/alps", "role=FORENSICS");
                }
                assertThat(post(host, "/alps", "mode=team").statusCode()).isEqualTo(303);
                assertThat(get(host, route).body()).contains("Η Επιθεώρηση θέλει ανοιχτή βάση").doesNotContain("Το καπάκι ανοίγει όταν ο δίσκος βγει μέχρι τέρμα");
                assertThat(get(reader, route).body()).contains("Το καπάκι ανοίγει όταν ο δίσκος βγει μέχρι τέρμα").doesNotContain("Η Επιθεώρηση θέλει ανοιχτή βάση");
                assertThat(post(player, route, move("brace", 0)).statusCode()).isEqualTo(401);
                assertThat(post(reader, route, move("brace", 0)).statusCode()).isEqualTo(403);
                var action = formRequest(route, move("brace", 0));
                var first = host.sendAsync(action, HttpResponse.BodyHandlers.ofString());
                var second = host.sendAsync(action, HttpResponse.BodyHandlers.ofString());
                assertThat(List.of(first.get().statusCode(), second.get().statusCode())).containsExactlyInAnyOrder(200, 409);
                assertThat(post(host, route, move("slide", 1)).statusCode()).isEqualTo(403);
                HttpClient examiner = size >= 3 ? third : host;
                assertThat(post(examiner, route,
                        "puzzle=identity&record=B-14&passenger=birth,mark,seal&archive=birth,mark,seal").statusCode())
                        .isEqualTo(200);
                if (size == 4) {
                    assertThat(get(fourth, route).body()).contains("Richard Red", "\"luggageState\":\"SUPPORTED\"");
                }
                assertThat(post(reader, route, move("inspect", 1)).statusCode()).isEqualTo(403);
                assertThat(post(host, route, move("inspect", 1)).statusCode()).isEqualTo(200);
                assertThat(post(reader, route, move("slide", 2)).statusCode()).isEqualTo(200);
                assertThat(post(reader, route, move("lift", 3)).statusCode()).isEqualTo(200);
                assertThat(get(host, route).body()).contains("Richard Red", "Vera Violet")
                        .containsOnlyOnce("\"id\":\"luggage-record\"");
                assertThat(get(reader, route).body()).contains("Richard Red", "Vera Violet");
            }
        }
    }

    private static final String TIMELINE_ORDER = "timeline-door,timeline-stop,timeline-encounter,timeline-alarm";

    @Test
    void soloTimelineValidatesFourUniqueCardsAndAllowsRetry() throws Exception {
        String route = "/api/alps/interrogation?solo";
        String action = "puzzle=timeline&order=";
        assertThat(post(player, route, action + TIMELINE_ORDER).statusCode()).isEqualTo(401);
        signIn(player, "SoloArchivist");
        post(player, "/alps", "mode=solo");

        for (String invalid : List.of("timeline-door,timeline-stop,timeline-alarm",
                TIMELINE_ORDER.replace("timeline-stop", "timeline-door"),
                TIMELINE_ORDER.replace("timeline-stop", "passenger-identity"))) {
            assertThat(post(player, route, action + invalid).statusCode()).isEqualTo(400);
        }
        assertThat(post(player, route,
                action + "timeline-door,timeline-stop,timeline-alarm,timeline-encounter").statusCode()).isEqualTo(422);
        assertThat(get(player, route).body()).doesNotContain("timeline-eyewitness", "19:30");
        var solved = post(player, route, action + TIMELINE_ORDER);
        assertThat(solved.statusCode()).isEqualTo(200);
        assertThat(solved.body()).contains("LS-07/SPZ", "timeline-response")
                .doesNotContain("Vincent Violet, αδελφός");
        assertThat(post(player, route, action + TIMELINE_ORDER).statusCode()).isEqualTo(409);
        assertThat(get(player, route).body()).containsOnlyOnce("\"id\":\"timeline-eyewitness\"");
    }

    private static String move(String action, int revision) {
        return "puzzle=luggage&action=" + action + "&revision=" + revision;
    }

    @Test
    void alibiNeedsTheVerifiedReceiptAndCanRecoverFromAnIrrelevantFinding() throws Exception {
        String terminal = "/api/alps/terminal?solo";
        String questions = "/api/alps/interrogation?solo";
        String transfer = "action=transfer&hour=19&record=cold-office";
        signIn(player, "Ana");
        post(player, "/alps", "mode=solo");

        assertThat(post(player, terminal, "action=archive&docket=K-17").statusCode()).isEqualTo(200);
        assertThat(get(player, questions).body()).contains("k17-technical-report", "k17-register-amendment", "k17-next-of-kin");
        assertThat(post(player, terminal, transfer).statusCode()).isEqualTo(409);
        assertThat(post(player, terminal, "action=weather&station=8507483").statusCode()).isEqualTo(422);
        assertThat(post(player, terminal, "action=search&query=Spiez").body()).contains("8507483", "8576333");
        assertThat(post(player, terminal, "action=weather&station=8576333").statusCode()).isEqualTo(422);
        assertThat(post(player, terminal, "action=weather&station=8507483").body()).contains("-3.1");
        assertThat(post(player, terminal, transfer.replace("hour=19", "hour=20")).statusCode()).isEqualTo(422);
        assertThat(post(player, terminal, transfer + "&temperature=-3.1").statusCode()).isEqualTo(400);
        assertThat(post(player, terminal, transfer).statusCode()).isEqualTo(200);
        assertThat(post(player, terminal, transfer).statusCode()).isEqualTo(409);
        assertThat(get(player, questions).body()).containsOnlyOnce("\"id\":\"spiez-transfer-receipt\"")
                .contains("Στο Spiez στις 19:00", "14/02/2025", "-3,1 °C", "κάτω από -2 °C",
                        "Open-Meteo, από αποθηκευμένα δεδομένα")
                .doesNotContain("vincent-spiez", "\"contradiction\":true");
        post(player, questions, "question=vincent&revision=0");
        assertThat(post(player, questions, "question=vincent-spiez&revision=0&evidence=spiez-temperature-context").body())
                .contains("δεν δείχνει ότι σηκώθηκα").doesNotContain("\"contradiction\":true");
        post(player, questions, "question=vincent-spiez&revision=1&action=reconsider");
        assertThat(post(player, questions, "question=vincent-spiez&revision=2&evidence=spiez-transfer-receipt").body())
                .contains("Βγήκα για τα γυαλιά μου.").containsOnlyOnce("\"contradiction\":true");
    }

    @ParameterizedTest
    @CsvSource({"2", "3", "4"})
    void onlyAnalystCanAcquireTerminalFindingsAndOtherTeamsCannotReadThem(int teamSize) throws Exception {
        String terminal = "/api/alps/terminal";
        String questions = "/api/alps/interrogation";
        signIn(player, "Analyst");
        post(player, "/teams", "name=Research");
        try (HttpClient partner = newPlayer(); HttpClient outsider = newPlayer();
             HttpClient detective = newPlayer(); HttpClient archivist = newPlayer()) {
            signIn(partner, "Interrogator");
            signIn(outsider, "Outsider");
            String invite = "code=" + inviteCode(player);
            post(partner, "/teams", invite);
            post(player, "/alps", "role=ANALYST");
            post(partner, "/alps", "role=INTERROGATOR");
            if (teamSize >= 3) {
                signIn(detective, "Detective");
                post(detective, "/teams", invite);
                post(detective, "/alps", "role=DETECTIVE");
            }
            if (teamSize == 4) {
                signIn(archivist, "Archivist");
                post(archivist, "/teams", invite);
                post(archivist, "/alps", "role=FORENSICS");
            }
            assertThat(post(player, "/alps", "mode=team").statusCode()).isEqualTo(303);

            assertThat(post(partner, terminal, "action=search&query=Spiez").statusCode()).isEqualTo(403);
            assertThat(post(outsider, terminal, "action=archive&docket=K-17").statusCode()).isEqualTo(403);
            assertThat(post(player, terminal, "action=archive&docket=K-17").statusCode()).isEqualTo(200);
            assertThat(post(player, terminal, "action=search&query=Spiez").statusCode()).isEqualTo(200);
            assertThat(post(player, terminal, "action=weather&station=8507483").statusCode()).isEqualTo(200);
            assertThat(post(player, terminal, "action=transfer&hour=19&record=cold-office").statusCode()).isEqualTo(200);
            var team = teamSize == 2 ? List.of(player, partner)
                    : teamSize == 3 ? List.of(player, partner, detective) : List.of(player, partner, detective, archivist);
            HttpClient timelineOwner = teamSize == 4 ? archivist : teamSize == 3 ? player : partner;
            HttpClient otherRole = timelineOwner == player ? partner : player;
            String timeline = "puzzle=timeline&order=" + TIMELINE_ORDER;
            assertThat(post(outsider, questions, timeline).statusCode()).isEqualTo(403);
            assertThat(post(otherRole, questions, timeline).statusCode()).isEqualTo(403);
            assertThat(post(timelineOwner, questions, timeline).statusCode()).isEqualTo(200);
            for (HttpClient member : team) {
                assertThat(get(member, questions).body()).contains("k17-technical-report", "spiez-transfer-receipt")
                        .containsOnlyOnce("\"id\":\"timeline-reconstruction\"");
            }
            assertThat(get(outsider, questions).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void delayedStationLookupDoesNotHoldTheGameLockAndCannotOutliveSignOut() throws Exception {
        var requested = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var delayed = new AlpsArchiveClient(true, url -> {
            requested.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IOException("Test did not release station request");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
            throw new java.net.SocketTimeoutException();
        });
        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("delayed.db"), delayed);
        server.start();
        signIn(player, "Analyst");
        post(player, "/teams", "name=Slow");
        try (HttpClient partner = newPlayer()) {
            signIn(partner, "Interrogator");
            post(partner, "/teams", "code=" + inviteCode(player));
            post(player, "/alps", "role=ANALYST");
            post(partner, "/alps", "role=INTERROGATOR");
            post(player, "/alps", "mode=team");
            var pending = player.sendAsync(formRequest("/api/alps/terminal", "action=search&query=Spiez"),
                    HttpResponse.BodyHandlers.ofString());
            try {
                assertThat(requested.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(post(partner, "/api/alps/interrogation", "question=vincent&revision=0").statusCode())
                        .isEqualTo(200);
                assertThat(post(player, "/logout", "confirm=yes").statusCode()).isEqualTo(303);
            } finally {
                release.countDown();
            }
            assertThat(pending.get().statusCode()).isEqualTo(409);
            signIn(player, "Analyst");
            assertThat(post(player, "/api/alps/terminal", "action=weather&station=8507483").statusCode())
                    .isEqualTo(422);
        }
    }

    @Test
    void catalogLinksToTheProtectedMissionAndBack() throws Exception {
        String catalog = get(player, "/").body();
        assertThat(catalog).contains("href=\"/play\"");
        assertThat(catalog).doesNotContain("id=\"room-form\"");
        signIn(player, "Keeper");
        String mission = get(player, "/play").body();
        assertThat(mission).contains("id=\"room-form\"");
        assertThat(mission).contains("class=\"brand catalog-back\" href=\"/\"");
    }

    @Test
    void servesTheSceneAndOnlyAllowlistedResources() throws Exception {
        signIn(player, "Keeper");
        for (String path : List.of("/", "/play", "/app.js", "/style.css", "/lighthouse.png")) {
            HttpResponse<String> response = get(player, path);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Security-Policy").orElseThrow()
                    ).contains("frame-ancestors 'none'");
            assertThat(response.headers().firstValue("X-Content-Type-Options").orElseThrow()).isEqualTo("nosniff");
        }
        assertThat(get(player, "/docs/assignment.pdf").statusCode()).isEqualTo(404);
        assertThat(get(player, "/../pom.xml").statusCode()).isEqualTo(404);
    }

    @Test
    void mediaAndFontsAreServedAsUnmodifiedBinaryFiles() throws Exception {
        var assets = Map.of("/lighthouse.png", "image/png", "/alps-train.webp", "image/webp",
                "/alps-train.mp4", "video/mp4", "/fonts/GFSDidot-Regular.ttf", "font/ttf",
                "/fonts/GFSNeohellenic.ttf", "font/ttf");
        for (var asset : assets.entrySet()) {
            String path = asset.getKey();
            var response = player.send(HttpRequest.newBuilder(URI.create(server.url() + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type")).contains(asset.getValue());
            try (var source = DemoServer.class.getResourceAsStream("/web" + path)) {
                assertThat(response.body()).containsExactly(source.readAllBytes());
            }
        }
    }

    @Test
    void engineRejectsWrongActionsAndKeepsTheLastSafeStep() throws Exception {
        var initial = enter(player, "Ana", "");
        assertThat(initial.statusCode()).isEqualTo(201);

        try (HttpClient operator = newPlayer()) {
            enter(operator, "Manos", inviteCode(player));
            assertProgress(act(player, "open-valve", 0), 1, false);

            var wrong = act(player, "vent-line", 1);

            assertThat(wrong.statusCode()).isEqualTo(422);
            assertProgress(wrong, 1, false);
            assertThat(act(player, "prime-pump", 1).statusCode()).isEqualTo(429);
            assertProgress(get(operator, ENGINE), 1, false);
        }
    }

    @Test
    void engineManualAndControlsBelongToDifferentPlayers() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient operator = newPlayer()) {
            assertThat(get(operator, ENGINE).statusCode()).isEqualTo(401);
            var joined = enter(operator, "Manos", code.toLowerCase(Locale.ROOT));

            assertThat(joined.statusCode()).isEqualTo(200);
            assertThat(joined.body()).contains("\"seat\":1", "Μηδενική πίεση", "Manos");
            assertThat(get(player, ENGINE).body()).contains("\"seat\":0", "\"manual\":null");
            assertThat(act(operator, "open-valve", 0).statusCode()).isEqualTo(409);
            solvePath(player, operator, "engine");
            assertProgress(get(player, ENGINE), 4, true);
            assertProgress(get(operator, ENGINE), 4, true);
        }
    }

    @Test
    void radioShowsPrivateSignalsAndRequiresBothSessions() throws Exception {
        assertThat(get(player, "/api/radio").statusCode()).isEqualTo(401);
        assertThat(post(player, "/api/radio", "signal=000").statusCode()).isEqualTo(401);
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        String firstSignal = radioSignal(player);
        assertThat(firstSignal.chars().distinct().count()).isEqualTo(3);
        assertThat(post(player, "/api/radio", "signal=" + firstSignal).statusCode()).isEqualTo(409);

        try (HttpClient partner = newPlayer(); HttpClient outsider = newPlayer()) {
            assertThat(enter(partner, "Dana", code).statusCode()).isEqualTo(200);
            assertThat(get(partner, "/api/radio").body()).contains("\"signal\":null", "\"message\":null", "−−−−−");
            assertThat(get(player, "/api/radio").body()).contains("\"key\":[]");
            assertThat(get(player, ENGINE).body()).doesNotContain("\"signal\"");
            assertThat(post(partner, "/api/radio", "signal=" + firstSignal).statusCode()).isEqualTo(409);
            assertThat(post(player, "/api/radio", "signal=" + firstSignal + "&seat=1").statusCode()).isEqualTo(400);

            assertThat(post(player, "/api/radio", "signal=" + firstSignal).statusCode()).isEqualTo(200);
            assertThat(get(player, ENGINE).body()).contains("\"message\":\"" + firstSignal + "\"");
            assertThat(get(partner, ENGINE).body()).contains("\"message\":\"" + firstSignal + "\"");
            assertProgress(get(player, ENGINE), 0, false);
            assertThat(enter(outsider, "Manos", "").statusCode()).isEqualTo(201);
            assertThat(get(outsider, ENGINE).body()).contains("\"message\":null");
        }
    }

    @Test
    void archiveWeatherAndSettingAreVisibleOnlyToTheCorrectPlayers() throws Exception {
        String archive = "/api/archive";
        assertThat(get(player, archive).statusCode()).isEqualTo(401);
        assertThat(post(player, archive, "setting=3").statusCode()).isEqualTo(401);
        assertThat(enter(player, "Alex", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer(); HttpClient otherRoom = newPlayer()) {
            assertThat(enter(partner, "Dana", code).statusCode()).isEqualTo(200);
            assertThat(enter(otherRoom, "Sam", "").statusCode()).isEqualTo(201);
            var clue = get(player, archive);
            assertThat(clue.statusCode()).isEqualTo(200);
            assertThat(clue.body()).contains("\"report\":[]", "\"identified\":false", "Akrotiri lighthouse");
            assertThat(get(partner, archive).body()).contains("\"title\":null");
            assertThat(post(player, archive, "setting=3").statusCode()).isEqualTo(409);
            assertThat(post(player, archive, "record=Q60750512").statusCode()).isEqualTo(409);
            assertThat(post(player, archive, "setting=invalid").statusCode()).isEqualTo(400);

            assertThat(post(partner, archive, "record=Q60750512").statusCode()).isEqualTo(200);
            assertThat(get(partner, archive).body()).contains("\"hour\":17,\"gust\":60.8,\"direction\":\"Β\"");
            assertThat(get(player, archive).body()).contains("\"report\":[]", "\"identified\":true");
            assertThat(post(partner, archive, "setting=3").statusCode()).isEqualTo(409);
            assertThat(post(player, archive, "setting=3").statusCode()).isEqualTo(200);
            assertThat(get(partner, ENGINE).body()).contains("\"setting\":\"3\"");
            assertThat(get(otherRoom, ENGINE).body()).contains("\"setting\":null");
            assertProgress(get(player, ENGINE), 0, false);
        }
    }

    @Test
    void playAllowsFramingWikidataAndLeavesTheCatalogClosedToFrames() throws Exception {
        signIn(player, "Keeper");
        var play = get(player, "/play");
        var catalog = get(player, "/");

        assertThat(play.headers().firstValue("Content-Security-Policy"))
                .hasValueSatisfying(policy -> assertThat(policy).contains("frame-src https://www.wikidata.org"));
        assertThat(play.body()).contains("id=\"wikidata-frame\"", "sandbox=\"allow-forms allow-scripts allow-same-origin\"");
        assertThat(catalog.headers().firstValue("Content-Security-Policy"))
                .hasValueSatisfying(policy -> assertThat(policy).contains("frame-src 'none'"));
    }

    @Test
    void completingTheLanternRequiresARoomSession() throws Exception {
        var response = post(player, LANTERN, "setting=3&power=240&message=signal");

        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void rejectedGuessesThrottleBothPlayersWithoutAdvancingTheRoom() throws Exception {
        assertThat(enter(player, "Alex", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer()) {
            enter(partner, "Dana", code);
            String correctSignal = radioSignal(player);
            String wrongSignal = correctSignal.equals("000") ? "001" : "000";
            solvePath(player, partner, "engine");
            assertThat(post(partner, "/api/archive", "record=Q1").statusCode()).isEqualTo(422);
            assertThat(post(partner, "/api/archive", "record=Q60750512").statusCode()).isEqualTo(429);
            assertThat(post(player, "/api/radio", "signal=" + wrongSignal).statusCode()).isEqualTo(422);
            assertThat(post(player, "/api/radio", "signal=" + correctSignal).statusCode()).isEqualTo(429);

            assertThat(get(partner, ENGINE).body()).contains("\"setting\":null", "\"message\":null",
                    "\"lanternReady\":false");
        }
    }

    @Test
    void wrongLanternAnswerThrottlesBothPlayers() throws Exception {
        assertThat(enter(player, "Alex", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer()) {
            enter(partner, "Dana", code);
            for (String path : List.of("archive", "engine", "radio")) {
                solvePath(player, partner, path);
            }

            var wrong = post(player, LANTERN, "setting=wrong&power=240&message=wrong");
            var retry = post(partner, LANTERN, "setting=wrong&power=240&message=wrong");

            assertThat(wrong.statusCode()).isEqualTo(422);
            assertThat(retry.statusCode()).isEqualTo(429);
            assertThat(retry.body()).contains("\"lanternLit\":false", "\"completion\":null");
        }
    }

    @Test
    void lanternRequiresDecodedRadioSignalInsteadOfStaticPhrase() throws Exception {
        assertThat(enter(player, "Alex", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer()) {
            enter(partner, "Dana", code);
            for (String path : List.of("archive", "engine", "radio")) {
                solvePath(player, partner, path);
            }

            var rejected = post(player, LANTERN, "setting=3&power=240&message="
                    + URLEncoder.encode("Τρεις σύντομες αναλαμπές", StandardCharsets.UTF_8));

            assertThat(rejected.statusCode()).isEqualTo(422);
            assertThat(rejected.body()).contains("\"lanternLit\":false", "\"completion\":null");
        }
    }

    @Test
    void lanternRequiresTheWeatherDerivedSetting() throws Exception {
        assertThat(enter(player, "Alex", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer()) {
            enter(partner, "Dana", code);
            String signal = radioSignal(player);
            for (String path : List.of("archive", "engine", "radio")) {
                solvePath(player, partner, path);
            }

            var rejected = post(player, LANTERN, "setting=4&power=240&message=" + signal);

            assertThat(rejected.statusCode()).isEqualTo(422);
            assertThat(rejected.body()).contains("\"lanternLit\":false", "\"completion\":null");
        }
    }

    @ParameterizedTest(name = "{0}, {1}, {2}")
    @CsvSource({"archive, engine, radio, 240V", "radio, archive, engine, 240+V"})
    void lanternRequiresAllThreeFindingsAndSharesCompletion(
            String firstPath, String secondPath, String thirdPath, String formattedPower) throws Exception {
        try (HttpClient first = newPlayer(); HttpClient partner = newPlayer()) {
            Instant beforeRoom = Instant.now();
            assertThat(enter(first, "Alex", "").statusCode()).isEqualTo(201);
            String code = inviteCode(first);
            assertThat(enter(partner, "Dana", code).statusCode()).isEqualTo(200);
            String signal = radioSignal(first);
            String answer = "setting=3&power=240&message=" + signal;
            for (String path : List.of(firstPath, secondPath, thirdPath)) {
                var early = post(first, LANTERN, answer);
                assertThat(early.statusCode()).isEqualTo(409);
                assertThat(early.body()).contains("\"lanternReady\":false,\"lanternLit\":false");
                solvePath(first, partner, path);
            }
            var ready = get(partner, ENGINE).body();
            assertThat(ready).contains("\"power\":240,\"message\":\"" + signal + "\","
                    + "\"setting\":\"3\"");
            assertThat(ready).contains("\"lanternReady\":true,\"lanternLit\":false");
            assertThat(ready).contains("\"completion\":null");
            assertThat(post(first, LANTERN, "power=240").statusCode()).isEqualTo(400);
            var firstConfirmation = post(first, LANTERN, answer.replace("power=240", "power=" + formattedPower));
            assertThat(firstConfirmation.statusCode()).isEqualTo(200);
            assertThat(firstConfirmation.body()).contains("\"lanternLit\":false", "\"lanternConfirmed\":true", "\"completion\":null");
            assertThat(post(first, LANTERN, answer).body()).contains("\"lanternLit\":false", "\"completion\":null");
            assertThat(get(partner, ENGINE).body()).contains("\"lanternConfirmed\":false", "\"partnerLanternConfirmed\":true");

            var solved = post(partner, LANTERN, answer);
            assertThat(solved.statusCode()).isEqualTo(200);
            assertThat(solved.body()).contains("\"lanternLit\":true");
            var completion = COMPLETION.matcher(solved.body());
            assertThat(completion.find()).as("Response body: %s", solved.body()).isTrue();
            Instant completedAt = Instant.parse(completion.group(1));
            assertThat(completedAt).isBetween(beforeRoom, Instant.now());
            var retry = post(partner, LANTERN, answer);
            assertThat(retry.statusCode()).isEqualTo(200);
            assertThat(retry.body()).contains(completion.group());
            assertThat(get(partner, ENGINE).body()).contains(completion.group());
        }
    }

    @Test
    void replacingAPlayerRequiresTheirOwnLanternConfirmation() throws Exception {
        enter(player, "Ana", "");
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer(); HttpClient replacement = newPlayer()) {
            enter(partner, "Manos", code);
            String answer = "setting=3&power=240&message=" + radioSignal(player);
            for (String path : List.of("archive", "engine", "radio")) {
                solvePath(player, partner, path);
            }
            assertThat(post(partner, LANTERN, answer).statusCode()).isEqualTo(200);
            assertThat(post(partner, "/teams", "leave=yes").statusCode()).isEqualTo(303);

            assertThat(post(player, LANTERN, answer).statusCode()).isEqualTo(409);
            assertThat(enter(replacement, "Dana", code).statusCode()).isEqualTo(200);
            assertThat(post(player, LANTERN, answer).body()).contains("\"lanternLit\":false");
            assertThat(post(replacement, LANTERN, answer).body()).contains("\"lanternLit\":true");
        }
    }

    private void solvePath(HttpClient first, HttpClient partner, String path) throws Exception {
        switch (path) {
            case "archive" -> {
                assertThat(post(partner, "/api/archive", "record=Q60750512").statusCode()).isEqualTo(200);
                assertThat(post(first, "/api/archive", "setting=3").statusCode()).isEqualTo(200);
            }
            case "engine" -> {
                assertProgress(act(first, "open-valve", 0), 1, false);
                assertProgress(act(first, "prime-pump", 1), 2, false);
                assertProgress(act(first, "start-generator", 2), 3, false);
                assertProgress(act(first, "close-breaker", 3), 4, true);
            }
            case "radio" -> assertThat(post(first, "/api/radio", "signal=" + radioSignal(first))
                    .statusCode()).isEqualTo(200);
            default -> throw new AssertionError("Unknown path " + path);
        }
    }

    private String radioSignal(HttpClient client) throws Exception {
        HttpResponse<String> response = get(client, "/api/radio");
        assertThat(response.statusCode()).isEqualTo(200);
        var match = Pattern.compile("\"signal\":\"([^\"]+)\"").matcher(response.body());
        assertThat(match.find()).isTrue();
        String signal = match.group(1);
        List<String> digits = List.of("−−−−−", "·−−−−", "··−−−", "···−−", "····−",
                "·····", "−····", "−−···", "−−−··", "−−−−·");
        StringBuilder decoded = new StringBuilder();
        for (String pulse : signal.split(" / ")) {
            int digit = digits.indexOf(pulse);
            assertThat(digit).isNotNegative();
            decoded.append(digit);
        }
        return decoded.toString();
    }

    @Test
    void onlyTeamMembersCanPlayAndTeamsHaveSeparateProgress() throws Exception {
        signIn(player, "Ana");
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(403);
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        try (HttpClient other = newPlayer(); HttpClient teammate = newPlayer()) {
            assertThat(enter(other, "Manos", "").statusCode()).isEqualTo(201);
            assertThat(post(other, "/teams", "code=" + inviteCode(player)).statusCode()).isEqualTo(409);
            assertThat(enter(teammate, "Dana", inviteCode(player)).statusCode()).isEqualTo(200);
            assertProgress(act(player, "open-valve", 0), 1, false);
            assertProgress(get(other, ENGINE), 0, false);
        }
    }

    @Test
    void leavingReleasesMembershipAndRevokesAccessToThePreviousShift() throws Exception {
        enter(player, "Ana", "");
        try (HttpClient other = newPlayer()) {
            enter(other, "Manos", inviteCode(player));

            assertThat(post(player, "/teams", "leave=yes").statusCode()).isEqualTo(303);

            assertThat(get(player, ENGINE).statusCode()).isEqualTo(401);
            assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(403);
            assertThat(get(other, "/teams").body()).contains("Δημιουργός · Κωδικός");
            assertThat(post(player, "/teams", "name=New+watch").statusCode()).isEqualTo(303);
        }
    }

    @Test
    void simultaneousJoinRequestsCanOnlyFillOneRemainingSeat() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(200);
        try (HttpClient other = newPlayer(); HttpClient third = newPlayer()) {
            signIn(other, "Second");
            signIn(third, "Third");
            assertThat(post(other, "/teams", "code=" + code).statusCode()).isEqualTo(303);
            assertThat(post(third, "/teams", "code=" + code).statusCode()).isEqualTo(303);
            var firstJoin = other.sendAsync(formRequest(ROOM, "start=yes"),
                    HttpResponse.BodyHandlers.ofString());
            var secondJoin = third.sendAsync(formRequest(ROOM, "start=yes"),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(List.of(firstJoin.get().statusCode(), secondJoin.get().statusCode()))
                    .containsExactlyInAnyOrder(200, 409);
            HttpClient excluded = firstJoin.get().statusCode() == 409 ? other : third;
            assertThat(get(excluded, ENGINE).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void simultaneousActionsCannotResetProgressFromTheSameRevision() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient other = newPlayer()) {
            assertThat(enter(other, "Manos", code).statusCode()).isEqualTo(200);
            HttpRequest request = formRequest(ENGINE, "action=open-valve&revision=0");
            var first = player.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            var second = player.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            assertThat(List.of(first.get().statusCode(), second.get().statusCode()))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(second.get().body()).isEqualTo(first.get().body());
            assertProgress(get(other, ENGINE), 1, false);
        }
    }

    @Test
    void simultaneousFindingsFromSeparatePathsAreSharedWithBothPlayers() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient other = newPlayer()) {
            assertThat(enter(other, "Manos", code).statusCode()).isEqualTo(200);
            assertProgress(act(player, "open-valve", 0), 1, false);
            assertProgress(act(player, "prime-pump", 1), 2, false);
            solvePath(player, other, "radio");
            assertThat(get(other, ENGINE).body()).contains("\"setting\":null,\"lanternReady\":false");

            assertThat(post(other, "/api/archive", "record=Q60750512").statusCode()).isEqualTo(200);
            assertProgress(act(player, "start-generator", 2), 3, false);
            var power = player.sendAsync(formRequest(ENGINE, "action=close-breaker&revision=3"),
                    HttpResponse.BodyHandlers.ofString());
            var setting = player.sendAsync(formRequest("/api/archive", "setting=3"),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(power.get().statusCode()).isEqualTo(200);
            assertThat(setting.get().statusCode()).isEqualTo(200);

            var shared = get(player, ENGINE);
            assertProgress(shared, 4, true);
            assertThat(shared.body()).contains("\"setting\":\"3\",\"lanternReady\":true");
            assertThat(get(other, ENGINE).body())
                    .contains("\"setting\":\"3\",\"lanternReady\":true");
        }
    }

    @Test
    void cannotSubmitWithoutASessionOrInventACompletion() throws Exception {
        assertThat(act(player, "open-valve", 0).statusCode()).isEqualTo(401);
        signIn(player, "Ana");
        assertThat(post(player, ROOM, "code=xyz").statusCode()).isEqualTo(400);
        assertThat(post(player, ROOM, "code=&name=Guest").statusCode()).isEqualTo(400);
        assertThat(post(player, ROOM, "code=&code=DEADBEEF").statusCode()).isEqualTo(400);
        assertThat(post(player, "/teams", "name=Watch").statusCode()).isEqualTo(303);
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(201);
        assertThat(act(player, "power%3A240", 0).statusCode()).isEqualTo(400);
        assertThat(act(player, "start-generator&solved=true", 0).statusCode()).isEqualTo(400);
        assertThat(act(player, "x".repeat(513), 0).statusCode()).isEqualTo(413);
        assertProgress(get(player, ENGINE), 0, false);
    }

    @Test
    void registersUniqueAccountsAndRejectsInvalidOrDuplicateRequests() throws Exception {
        HttpResponse<String> created = post(player, ACCOUNTS, "username=Thanos_25&password=Password123");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).isEqualTo("{\"username\":\"Thanos_25\"}");
        assertThat(created.body()).doesNotContain("Password123");

        HttpResponse<String> duplicate = post(player, ACCOUNTS,
                "username=thanos_25&password=OtherPass123");
        assertThat(duplicate.statusCode()).isEqualTo(409);

        assertThat(post(player, ACCOUNTS, "username=ab&password=Password123").statusCode()).isEqualTo(400);
        assertThat(post(player, ACCOUNTS, "username=validuser&password=short").statusCode()).isEqualTo(400);
        assertThat(post(player, ACCOUNTS, "username=validuser").statusCode()).isEqualTo(400);
        assertThat(post(player, ACCOUNTS, "username=validuser&password=Password123&extra=1").statusCode()).isEqualTo(400);
    }

    @Test
    void signsInImmediatelyAfterRegistration() throws Exception {
        assertThat(get(player, "/play").statusCode()).isEqualTo(303);

        var created = post(player, ACCOUNTS, "username=Keeper&password=Password123");

        assertThat(created.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "SameSite=Strict");
        assertThat(get(player, "/play").statusCode()).isEqualTo(200);
        assertThat(get(player, "/").body()).contains("Keeper", "Αποσύνδεση");
    }

    @Test
    void acceptsMaximumLengthUnicodePasswordAndBoundsTheRegistrationForm() throws Exception {
        String password = URLEncoder.encode("🗝".repeat(32), StandardCharsets.UTF_8);
        String tooLong = URLEncoder.encode("🗝".repeat(33), StandardCharsets.UTF_8);

        assertThat(post(player, ACCOUNTS, "username=Keeper&password=" + password).statusCode()).isEqualTo(201);
        assertThat(post(player, ACCOUNTS, "username=Second&password=" + tooLong).statusCode()).isEqualTo(400);
        assertThat(post(player, ACCOUNTS, "x".repeat(513)).statusCode()).isEqualTo(413);
        assertThat(post(player, ACCOUNTS, "username=Θάνος&password=Password123").statusCode()).isEqualTo(400);
    }

    @Test
    void failedShiftSaveDoesNotAdvanceTheSharedRevision() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        try (HttpClient partner = newPlayer()) {
            assertThat(enter(partner, "Manos", inviteCode(player)).statusCode()).isEqualTo(200);
            assertProgress(act(player, "open-valve", 0), 1, false);
            Path database = temporaryDirectory.resolve("escapehub.db");
            Path displaced = Files.move(database, temporaryDirectory.resolve("displaced.db"));
            Files.createDirectory(database);
            try {
                var failure = act(player, "prime-pump", 1);
                assertThat(failure.statusCode()).isEqualTo(503);
                assertProgress(failure, 1, false);
                assertThat(get(partner, ENGINE).body()).contains("\"revision\":1", "\"steps\":1");
            } finally {
                Files.delete(database);
                Files.move(displaced, database);
            }

            var retried = act(player, "prime-pump", 1);
            assertThat(retried.statusCode()).isEqualTo(200);
            assertProgress(retried, 2, false);
            server.close();
            server = new DemoServer(0, database);
            server.start();
            signIn(player, "Ana");
            var resumed = post(player, ROOM, "start=resume");
            assertThat(resumed.statusCode()).isEqualTo(201);
            assertProgress(resumed, 2, false);
        }
    }

    @Test
    void reportsStorageFailureAndAllowsLoginAfterRecoveryAndRestart() throws Exception {
        Path database = temporaryDirectory.resolve("escapehub.db");
        String form = "username=Keeper&password=Password123";
        assertThat(post(player, ACCOUNTS, form).statusCode()).isEqualTo(201);
        Path displaced = Files.move(database, temporaryDirectory.resolve("displaced.db"));
        Files.createDirectory(database);

        assertThat(post(player, ACCOUNTS, "username=Second&password=Password123").statusCode()).isEqualTo(503);
        assertThat(post(player, "/login", form + "&next=").statusCode()).isEqualTo(503);

        Files.delete(database);
        Files.move(displaced, database);
        server.close();
        server = new DemoServer(0, database);
        server.start();

        assertThat(post(player, ACCOUNTS, form).statusCode()).isEqualTo(409);
        assertThat(post(player, "/login", form + "&next=play").statusCode()).isEqualTo(303);
        assertThat(get(player, "/play").statusCode()).isEqualTo(200);
    }

    @Test
    void servesRegistrationPageAndItsScript() throws Exception {
        assertThat(get(player, "/").body()).contains("href=\"/register\"");
        HttpResponse<String> page = get(player, "/register");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("method=\"post\" action=\"/api/accounts\"");
        HttpResponse<String> script = get(player, "/register.js");
        assertThat(script.statusCode()).isEqualTo(200);
        assertThat(script.headers().firstValue("Content-Type").orElseThrow()).isEqualTo("text/javascript");
    }

    @Test
    void createsAPrivateTeamAndPersistsTheCreatorMembership() throws Exception {
        assertThat(get(player, "/teams").headers().firstValue("Location")).contains("/login");
        signIn(player, "Keeper");

        assertThat(post(player, "/teams", "name=North+%3Cwatch%3E").statusCode()).isEqualTo(303);
        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        signIn(player, "Keeper");

        assertThat(get(player, "/teams").body())
                .contains("North &lt;watch&gt;", "Δημιουργός")
                .containsPattern("<code>[0-9A-F]{12}</code>");
        assertThat(get(player, "/play").body()).contains("North &lt;watch&gt;").doesNotContain("{{team-name}}");
        try (HttpClient outsider = newPlayer()) {
            signIn(outsider, "Outsider");
            assertThat(get(outsider, "/teams").body()).doesNotContain("North", "<code>");
        }
    }

    @Test
    void joinsByInvitationOnceAndOnlyShowsTheCodeToTheCreator() throws Exception {
        signIn(player, "Keeper");
        post(player, "/teams", "name=North");
        var invite = Pattern.compile("<code>([0-9A-F]{12})</code>").matcher(get(player, "/teams").body());
        assertThat(invite.find()).isTrue();
        String code = invite.group(1).toLowerCase(Locale.ROOT);

        try (HttpClient member = newPlayer()) {
            signIn(member, "Partner");
            assertThat(post(member, "/teams", "code=wrong").statusCode()).isEqualTo(400);
            String unknownCode = code.equals("000000000000") ? "111111111111" : "000000000000";
            assertThat(post(member, "/teams", "code=" + unknownCode).statusCode()).isEqualTo(404);
            assertThat(post(member, "/teams", "code=" + code).statusCode()).isEqualTo(303);
            assertThat(post(member, "/teams", "code=" + code).statusCode()).isEqualTo(303);
            String page = get(member, "/teams").body();
            assertThat(page).containsOnlyOnce("<strong>North</strong>").contains("Μέλος · Δημιουργός: Keeper");
            assertThat(page).doesNotContain(invite.group(1));
        }
    }

    @Test
    void requiresAnAccountForTheMissionAndEveryGameEndpoint() throws Exception {
        var mission = get(player, "/play");
        assertThat(mission.statusCode()).isEqualTo(303);
        assertThat(mission.headers().firstValue("Location")).contains("/login?next=play");
        assertThat(get(player, "/login?next=play").body())
                .contains("name=\"next\" value=\"play\"", "href=\"/register?next=play\"");
        assertThat(get(player, "/register?next=play").body()).contains("href=\"/login?next=play\"");
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(401);
        assertThat(post(player, ROOM, "code=DEADBEEF").statusCode()).isEqualTo(401);
        for (String endpoint : List.of(ENGINE, "/api/archive", "/api/radio", LANTERN)) {
            assertThat(post(player, endpoint, "action=ignored").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void logsInWithAnExistingAccountAndOnlyRedirectsToKnownPages() throws Exception {
        post(player, ACCOUNTS, "username=Keeper&password=Password123");

        var login = post(player, "/login", "username=keeper&password=Password123&next=play");

        assertThat(login.statusCode()).isEqualTo(303);
        assertThat(login.headers().firstValue("Location")).contains("/play");
        assertThat(login.headers().firstValue("Set-Cookie").orElseThrow())
                .contains("HttpOnly", "SameSite=Strict", "Max-Age=28800");
        assertThat(get(player, "/play").statusCode()).isEqualTo(200);
        assertThat(get(player, "/").body()).contains("Keeper", "Αποσύνδεση");
        assertThat(post(player, "/teams", "name=Watch").statusCode()).isEqualTo(303);
        var room = post(player, ROOM, "start=yes");
        assertThat(room.statusCode()).isEqualTo(201);
        assertThat(room.body()).contains("\"players\":[\"Keeper\"]");
        var outbound = post(player, "/login", "username=Keeper&password=Password123&next=https%3A%2F%2Fother.example");
        assertThat(outbound.headers().firstValue("Location")).contains("/");
    }

    @Test
    void rejectsIncorrectCredentialsWithTheSameMessageAndNoCookie() throws Exception {
        post(player, ACCOUNTS, "username=Keeper&password=Password123");

        var wrong = post(player, "/login", "username=Keeper&password=WrongPassword&next=play");
        var unknown = post(player, "/login", "username=Nobody&password=WrongPassword&next=play");

        assertThat(wrong.statusCode()).isEqualTo(401);
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(wrong.body()).isEqualTo(unknown.body()).contains("λανθασμένα");
        assertThat(wrong.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(unknown.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @Test
    void limitsRepeatedLoginAttempts() throws Exception {
        String credentials = "username=Unknown&password=short&next=";
        for (int attempt = 0; attempt < 30; attempt++) {
            assertThat(post(player, "/login", credentials).statusCode()).isEqualTo(401);
        }

        var limited = post(player, "/login", credentials);

        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).contains("60");
        assertThat(limited.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @Test
    void logoutRevokesTheCookieAndSigningBackInUsesTheSameRoomSeat() throws Exception {
        post(player, ACCOUNTS, "username=Keeper&password=Password123");
        var login = post(player, "/login", "username=Keeper&password=Password123&next=play");
        String oldCookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        assertThat(post(player, "/teams", "name=Watch").statusCode()).isEqualTo(303);
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(201);

        var logout = post(player, "/logout", "confirm=yes");
        var oldRequest = HttpRequest.newBuilder(URI.create(server.url() + ENGINE)).header("Cookie", oldCookie).build();

        assertThat(logout.headers().firstValue("Set-Cookie").orElseThrow()).contains("Max-Age=0");
        assertThat(get(player, "/play").statusCode()).isEqualTo(303);
        try (HttpClient unauthenticated = newPlayer()) {
            assertThat(unauthenticated.send(oldRequest, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(401);
        }
        signIn(player, "Keeper");
        var resumed = get(player, ENGINE);
        assertThat(resumed.statusCode()).isEqualTo(200);
        assertThat(resumed.body()).contains("\"seat\":0", "\"players\":[\"Keeper\"]");
    }

    @Test
    void rejectsCrossOriginAndWrongMethodRequests() throws Exception {
        enter(player, "Ana", "");
        for (String path : List.of(ROOM, ENGINE, ACCOUNTS, "/login", "/logout")) {
            URI uri = URI.create(server.url() + path);
            HttpRequest crossOrigin = HttpRequest.newBuilder(uri).header("Origin", "https://other.example")
                    .POST(HttpRequest.BodyPublishers.ofString("name=Guest")).build();
            assertThat(player.send(crossOrigin, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
            HttpRequest wrongMethod = HttpRequest.newBuilder(uri).DELETE().build();
            assertThat(player.send(wrongMethod, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(405);
        }
        assertProgress(get(player, ENGINE), 0, false);
    }

    @Test
    void resumesSavedProgressAfterRestartWithSameSeatsAndOnlyForTheSameTeam() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        String signal;
        try (HttpClient partner = newPlayer()) {
            assertThat(enter(partner, "Manos", code).statusCode()).isEqualTo(200);
            signal = radioSignal(player);
            assertProgress(act(player, "open-valve", 0), 1, false);
            assertProgress(act(player, "prime-pump", 1), 2, false);
            assertThat(post(player, "/api/radio", "signal=" + signal).statusCode()).isEqualTo(200);
            assertThat(post(partner, "/api/archive", "record=Q60750512").statusCode()).isEqualTo(200);
        }

        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();

        try (HttpClient partner = newPlayer(); HttpClient outsider = newPlayer()) {
            signIn(player, "Ana");
            signIn(partner, "Manos");
            assertThat(enter(outsider, "Other", "").statusCode()).isEqualTo(201);

            assertThat(get(player, "/").body()).contains("Συνέχεια βάρδιας", "1 από 3 ευρήματα");
            assertThat(get(outsider, "/").body()).contains("Άνοιξε την αποστολή").doesNotContain("Συνέχεια βάρδιας");
            assertThat(get(player, ROOM).body())
                    .contains("\"isHost\":true", "\"roomActive\":false", "\"hasSavedProgress\":true", "\"savedFindings\":1");
            assertThat(get(partner, ROOM).body())
                    .contains("\"isHost\":false", "\"roomActive\":false", "\"hasSavedProgress\":true");

            assertThat(post(partner, ROOM, "start=resume").statusCode()).isEqualTo(403);
            assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(409);

            var resumedHost = post(player, ROOM, "start=resume");
            assertThat(resumedHost.statusCode()).isEqualTo(201);
            assertThat(resumedHost.body()).contains("\"seat\":0", "\"steps\":2", "\"message\":\"" + signal + "\"");

            var joinedPartner = post(partner, ROOM, "start=yes");
            assertThat(joinedPartner.statusCode()).isEqualTo(200);
            assertThat(joinedPartner.body()).contains("\"seat\":1", "\"steps\":2", "\"message\":\"" + signal + "\"");
            assertThat(get(partner, "/api/archive").body()).contains("\"identified\":true", "\"hour\":17");

            assertProgress(act(player, "start-generator", 2), 3, false);
            assertProgress(act(player, "close-breaker", 3), 4, true);
            assertThat(post(player, "/api/archive", "setting=3").statusCode()).isEqualTo(200);
            String answer = "setting=3&power=240&message=" + signal;
            assertThat(post(player, LANTERN, answer).statusCode()).isEqualTo(200);
            var lit = post(partner, LANTERN, answer);
            assertThat(lit.statusCode()).isEqualTo(200);
            assertThat(lit.body()).contains("\"lanternLit\":true");
        }

        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        signIn(player, "Ana");
        assertThat(get(player, ROOM).body()).contains("\"hasSavedProgress\":false");
        assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(201);
    }

    @Test
    void hostCanDiscardSavedProgressAndWarnsBeforeDeletingATeamWithProgress() throws Exception {
        assertThat(enter(player, "Ana", "").statusCode()).isEqualTo(201);
        String code = inviteCode(player);
        try (HttpClient partner = newPlayer()) {
            assertThat(enter(partner, "Manos", code).statusCode()).isEqualTo(200);
            solvePath(player, partner, "engine");
        }

        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        signIn(player, "Ana");

        var fresh = post(player, ROOM, "start=new");
        assertThat(fresh.statusCode()).isEqualTo(201);
        assertProgress(fresh, 0, false);

        try (HttpClient partner = newPlayer()) {
            signIn(partner, "Manos");
            assertThat(post(partner, ROOM, "start=yes").statusCode()).isEqualTo(200);
            assertProgress(act(player, "open-valve", 0), 1, false);
        }

        var warning = post(player, "/teams", "delete=yes");
        assertThat(warning.statusCode()).isEqualTo(200);
        assertThat(warning.body()).contains("Επιβεβαίωση διαγραφής", "Ακύρωση");
        assertThat(get(player, ROOM).body()).contains("\"inTeam\":true");

        assertThat(post(player, "/teams", "delete=confirm").statusCode()).isEqualTo(303);
        assertThat(get(player, ROOM).body()).contains("\"inTeam\":false");
        assertThat(get(player, ENGINE).statusCode()).isEqualTo(401);
    }
}
