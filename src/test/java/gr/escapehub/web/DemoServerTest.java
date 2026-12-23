package gr.escapehub.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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

    @ParameterizedTest
    @CsvSource({"1", "2", "3", "4"})
    void builderCreatesPlayableSharedMissionsAndRestoresCompletion(int players) throws Exception {
        String builder = "/api/builder";
        String play = "/api/custom-mission";
        assertThat(get(player, builder).statusCode()).isEqualTo(401);
        assertThat(get(player, "/builder").statusCode()).isEqualTo(303);
        signIn(player, "Maker");
        var library = JsonParser.parseString(get(player, builder).body()).getAsJsonObject();
        assertThat(library.getAsJsonArray("templates").size()).isEqualTo(2);
        var definition = JsonParser.parseString("""
                {"theme":"blank","title":"Our train","description":"Find the file","ending":"Ο φάκελος βρέθηκε",
                 "puzzles":[
                   {"type":"match","title":"Passengers","clue":"Match the seats","finding":"Seats found",
                    "options":["Alex","Clara","Simon"],"targets":["A","B","C"],"answer":"3,1,2"},
                   {"type":"code","title":"Case","clue":"Find the code","finding":"Case open",
                    "options":[],"targets":[],"answer":"3146"},
                   {"type":"sequence","title":"Archive","clue":"Order the steps","finding":"Archive found",
                    "options":["A","B","C"],"targets":[],"answer":"3,2,1"}]}
                """).getAsJsonObject();
        String data = URLEncoder.encode(definition.toString(), StandardCharsets.UTF_8);
        assertThat(post(player, builder, "action=create&definition=%7B%7D").statusCode()).isEqualTo(422);
        var created = post(player, builder, "action=create&definition=" + data);
        assertThat(created.statusCode()).isEqualTo(200);
        String code = JsonParser.parseString(created.body()).getAsJsonObject().get("code").getAsString();
        String solo = "&code=" + code + "&mode=solo";
        var preview = post(player, play, "action=start" + solo);
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.body()).contains("Alex", "Our train").doesNotContain("\"answer\"", "Ο φάκελος βρέθηκε");
        assertThat(post(player, play, "action=submit" + solo + "&puzzle=1&answer=3146").statusCode()).isEqualTo(200);
        try (HttpClient second = newPlayer(); HttpClient third = newPlayer(); HttpClient fourth = newPlayer();
             HttpClient outsider = newPlayer()) {
            signIn(outsider, "Outsider");
            assertThat(get(outsider, builder).body()).doesNotContain(code);
            assertThat(post(outsider, play, "action=start" + solo).statusCode()).isEqualTo(404);
            assertThat(post(outsider, builder, "action=save&code=" + code + "&definition=" + data).statusCode())
                    .isEqualTo(409);
            assertThat(post(outsider, builder, "action=delete&code=" + code).statusCode()).isEqualTo(404);
            assertThat(post(player, builder, "action=publish&code=" + code).statusCode()).isEqualTo(200);
            assertThat(post(player, builder, "action=save&code=" + code + "&definition=" + data).statusCode())
                    .isEqualTo(409);
            var team = List.of(player, second, third, fourth).subList(0, players);
            if (players > 1) {
                assertThat(post(player, "/teams", "name=Builder").statusCode()).isEqualTo(303);
                String invite = inviteCode(player);
                for (int i = 1; i < players; i++) {
                    signIn(team.get(i), "Partner" + i);
                    assertThat(post(team.get(i), "/teams", "code=" + invite).statusCode()).isEqualTo(303);
                }
            }
            String run = "&code=" + code + "&mode=" + (players == 1 ? "solo" : "team");
            var partner = team.getLast();
            if (players > 1) {
                assertThat(post(partner, play, "action=start" + run).statusCode()).isEqualTo(409);
                assertThat(post(outsider, play, "action=start" + run).statusCode()).isEqualTo(403);
            }
            var started = post(player, play, "action=start" + run);
            assertThat(started.statusCode()).isEqualTo(200);
            assertThat(started.body()).contains("\"solved\":[]");
            assertThat(post(partner, play, "action=start" + run).statusCode()).isEqualTo(200);
            assertThat(post(outsider, play, "action=start" + solo).body()).contains("\"solved\":[]");
            assertThat(post(player, play, "action=submit" + run + "&puzzle=0&answer=1,2,3").statusCode()).isEqualTo(422);
            assertThat(post(partner, play, "action=submit" + run + "&puzzle=0&answer=3,1,2").statusCode()).isEqualTo(429);

            var codeAttempt = player.sendAsync(formRequest(play, "action=submit" + run + "&puzzle=1&answer=3146"),
                    HttpResponse.BodyHandlers.ofString());
            var sequenceAttempt = partner.sendAsync(formRequest(play, "action=submit" + run + "&puzzle=2&answer=3,2,1"),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(codeAttempt.get().statusCode()).isEqualTo(200);
            assertThat(sequenceAttempt.get().statusCode()).isEqualTo(200);
            for (var member : team) {
                var state = JsonParser.parseString(post(member, play, "action=poll" + run).body()).getAsJsonObject();
                assertThat(state.getAsJsonArray("solved").size()).isEqualTo(2);
                assertThat(state.has("durationSeconds")).isFalse();
            }

            Thread.sleep(2100);
            String finish = "action=submit" + run + "&puzzle=0&answer=3,1,2";
            var first = player.sendAsync(formRequest(play, finish), HttpResponse.BodyHandlers.ofString());
            var last = partner.sendAsync(formRequest(play, finish), HttpResponse.BodyHandlers.ofString());
            assertThat(first.get().statusCode()).isEqualTo(200);
            assertThat(last.get().statusCode()).isEqualTo(200);
            var finished = JsonParser.parseString(first.get().body()).getAsJsonObject();
            assertThat(finished.getAsJsonArray("solved").size()).isEqualTo(3);
            assertThat(finished.get("durationSeconds").getAsLong()).isGreaterThanOrEqualTo(2);
            assertThat(JsonParser.parseString(last.get().body())).isEqualTo(finished);
            server.close();
            server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
            server.start();
            signIn(player, "Maker");
            for (int i = 1; i < players; i++) {
                signIn(team.get(i), "Partner" + i);
            }
            for (var member : team) {
                assertThat(JsonParser.parseString(post(member, play, "action=start" + run).body())).isEqualTo(finished);
            }
            assertThat(post(player, builder, "action=delete&code=" + code).statusCode()).isEqualTo(200);
            assertThat(post(player, play, "action=poll" + run).statusCode()).isEqualTo(404);
        }
    }

    private static JsonObject expandedMission() {
        return JsonParser.parseString("""
                {"theme":"blank","title":"Our case","description":"Investigate","ending":"Solved",
                 "puzzles":[
                   {"type":"morse","title":"Signals","clue":"Read the pulses","finding":"Radio found",
                    "options":[],"targets":[],"answer":"729","split":true,"partnerClue":"Use the key"},
                   {"type":"lock","title":"Case","clue":"Unlock the case","finding":"Case open",
                    "options":[],"targets":[],"answer":"0518","split":true,"partnerClue":"Private clue 0518"},
                   {"type":"documents","title":"Records","clue":"Compare records","finding":"Match found",
                    "options":["Date","Number","Seal"],"targets":[],"split":true,"documents":[
                      {"title":"Reference","fields":["1982","A27","Red"]},
                      {"title":"Record A","fields":["1982","B14","Blue"]},
                      {"title":"Record B","fields":["1982","A27","Red"]},
                      {"title":"Record C","fields":["1983","A27","Blue"]}]},
                   {"type":"code","title":"Final code","clue":"Find the code","finding":"Code found",
                    "options":[],"targets":[],"answer":"open","split":true,"partnerClue":"Say open"}]}
                """).getAsJsonObject();
    }

    @Test
    void individualPuzzlePreviewValidatesUnsavedDataWithoutWritingProgress() throws Exception {
        signIn(player, "Maker");
        var puzzles = expandedMission().getAsJsonArray("puzzles");
        var answers = List.of("729", "0518", "2:1,2,3", "open");
        for (int i = 0; i < puzzles.size(); i++) {
            String request = "action=preview&puzzle=" + URLEncoder.encode(puzzles.get(i).toString(), StandardCharsets.UTF_8);
            var preview = post(player, "/api/builder", request);
            assertThat(preview.statusCode()).isEqualTo(200);
            assertThat(preview.body()).contains("\"correct\":false").doesNotContain("\"answer\"");
            assertThat(post(player, "/api/builder", request + "&answer=wrong").body()).contains("\"correct\":false");
            assertThat(post(player, "/api/builder", request + "&answer=" + answers.get(i)).body())
                    .contains("\"correct\":true", puzzles.get(i).getAsJsonObject().get("finding").getAsString());
        }
        var lock = puzzles.get(1).getAsJsonObject();
        lock.addProperty("answer", "518");
        var documents = puzzles.get(2).getAsJsonObject();
        documents.getAsJsonArray("documents").get(1).getAsJsonObject().add("fields",
                documents.getAsJsonArray("documents").get(0).getAsJsonObject().get("fields").deepCopy());
        for (var invalid : List.of(lock, documents)) {
            assertThat(post(player, "/api/builder", "action=preview&puzzle="
                    + URLEncoder.encode(invalid.toString(), StandardCharsets.UTF_8)).statusCode()).isEqualTo(422);
        }
        assertThat(JsonParser.parseString(get(player, "/api/builder").body()).getAsJsonObject()
                .getAsJsonArray("missions").isEmpty()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"1", "2", "3", "4"})
    void builderDistributesCluesAndValidatesEachSolver(int players) throws Exception {
        signIn(player, "Maker");
        String code = saveTemplate(expandedMission());
        String run = "&code=" + code + "&mode=" + (players == 1 ? "solo" : "team");
        String play = "/api/custom-mission";
        try (HttpClient second = newPlayer(); HttpClient third = newPlayer(); HttpClient fourth = newPlayer();
             HttpClient outsider = newPlayer()) {
            var team = List.of(player, second, third, fourth).subList(0, players);
            if (players > 1) {
                assertThat(post(player, "/teams", "name=Case").statusCode()).isEqualTo(303);
                String invite = inviteCode(player);
                for (int i = 1; i < players; i++) {
                    signIn(team.get(i), "Partner" + i);
                    assertThat(post(team.get(i), "/teams", "code=" + invite).statusCode()).isEqualTo(303);
                }
            }
            signIn(outsider, "Outsider");
            assertThat(post(outsider, play, "action=start&code=" + code + "&mode=solo").statusCode()).isEqualTo(404);
            assertThat(post(player, play, "action=start" + run).statusCode()).isEqualTo(200);
            for (int i = 0; i < players; i++) {
                var response = post(team.get(i), play, "action=start" + run);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.body()).doesNotContain("\"answer\"", "Radio found", "Match found");
                var puzzles = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("puzzles");
                for (int j = 0; j < puzzles.size(); j++) {
                    var puzzle = puzzles.get(j).getAsJsonObject();
                    boolean solver = players == 1 || i == j % players;
                    boolean helper = players == 1 || i == (j % players + players / 2) % players;
                    assertThat(puzzle.get("role").getAsString()).isEqualTo(players == 1 ? "all"
                            : solver ? "solve" : helper ? "clue" : "observe");
                    assertThat(puzzle.get("clue").getAsString().isBlank()).isEqualTo(!solver);
                    if (j == 0) {
                        assertThat(puzzle.get("signal").getAsString().isBlank()).isEqualTo(!solver);
                        assertThat(puzzle.getAsJsonArray("morseKey").size()).isEqualTo(helper ? 10 : 0);
                    } else if (j == 1) {
                        assertThat(puzzle.get("partnerClue").getAsString()).isEqualTo(helper ? "Private clue 0518" : "");
                    } else if (j == 2) {
                        assertThat(puzzle.has("reference")).isEqualTo(helper);
                        assertThat(puzzle.getAsJsonArray("documents").size()).isEqualTo(solver ? 3 : 0);
                    }
                }
            }
            var answers = List.of("729", "0518", "2:1,2,3", "open");
            for (int i = 0; i < answers.size(); i++) {
                String submit = "action=submit" + run + "&puzzle=" + i + "&answer=" + answers.get(i);
                if (players > 1) {
                    assertThat(post(team.get((i + 1) % players), play, submit).statusCode()).isEqualTo(403);
                }
                assertThat(post(team.get(i % players), play, submit).statusCode()).isEqualTo(200);
            }
            for (var member : team) {
                var response = post(member, play, "action=poll" + run);
                var state = JsonParser.parseString(response.body()).getAsJsonObject();
                assertThat(state.getAsJsonArray("solved").size()).isEqualTo(4);
                assertThat(state.has("durationSeconds")).isTrue();
                assertThat(response.body()).contains("Radio found", "Case open", "Match found", "Code found");
            }
            server.close();
            server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
            server.start();
            for (int i = 0; i < players; i++) {
                signIn(team.get(i), i == 0 ? "Maker" : "Partner" + i);
                assertThat(post(team.get(i), play, "action=start" + run).body()).contains("Match found", "durationSeconds");
            }
        }
    }

    private JsonObject template(int index) throws Exception {
        return JsonParser.parseString(get(player, "/api/builder").body()).getAsJsonObject()
                .getAsJsonArray("templates").get(index).getAsJsonObject();
    }

    private String saveTemplate(JsonObject definition) throws Exception {
        var created = post(player, "/api/builder", "action=create&definition="
                + URLEncoder.encode(definition.toString(), StandardCharsets.UTF_8));
        assertThat(created.statusCode()).isEqualTo(200);
        return JsonParser.parseString(created.body()).getAsJsonObject().get("code").getAsString();
    }

    @Test
    void fullLighthouseTemplateUsesTheOriginalRoomAndEditedPuzzleData() throws Exception {
        signIn(player, "Maker");
        var definition = template(0);
        var settings = definition.getAsJsonObject("lighthouse");
        settings.addProperty("signal", "581");
        settings.addProperty("power", "315");
        settings.add("sequence", JsonParser.parseString("""
                ["vent-line","prime-pump","drain-tank","close-breaker"]
                """));
        settings.add("positions", JsonParser.parseString("[1,2,3,4,5,6,7,8]"));
        String code = saveTemplate(definition);
        String query = "?mission=" + code;
        try (HttpClient partner = newPlayer(); HttpClient stranger = newPlayer()) {
            signIn(partner, "Partner");
            signIn(stranger, "Stranger");
            assertThat(get(stranger, "/play" + query).statusCode()).isEqualTo(404);
            assertThat(post(player, "/teams", "name=Builder").statusCode()).isEqualTo(303);
            assertThat(post(partner, "/teams", "code=" + inviteCode(player)).statusCode()).isEqualTo(303);
            assertThat(get(player, "/play" + query).body()).isEqualTo(get(player, "/play").body());
            assertThat(post(player, ROOM, "start=yes").statusCode()).isEqualTo(201);
            assertThat(post(player, ROOM + query, "start=yes").statusCode()).isEqualTo(201);
            assertThat(post(partner, ROOM + query, "start=yes").statusCode()).isEqualTo(200);
            assertThat(get(partner, ENGINE + query).body()).contains("Μηδενική πίεση: άνοιξε την εξαέρωση.", "Σταθερή ροή: άδειασε τη δεξαμενή.")
                    .doesNotContain("Μηδενική πίεση: άνοιξε την παροχή");
            assertThat(get(player, "/api/radio" + query).body()).contains("····· / −−−·· / ·−−−−");
            assertThat(post(player, "/api/radio" + query, "signal=581").statusCode()).isEqualTo(200);
            var order = List.of("vent-line", "prime-pump", "drain-tank", "close-breaker");
            for (int i = 0; i < order.size(); i++) {
                assertThat(post(player, ENGINE + query, "action=" + order.get(i) + "&revision=" + i).statusCode())
                        .isEqualTo(200);
            }
            assertThat(get(player, ENGINE + query).body()).contains("\"power\":315");
            assertProgress(get(player, ENGINE), 0, false);
            assertThat(post(partner, "/api/archive" + query, "record=Q60750512").statusCode()).isEqualTo(200);
            String setting = ArchiveWeather.snapshot().setting(List.of(1, 2, 3, 4, 5, 6, 7, 8));
            assertThat(post(player, "/api/archive" + query, "setting=" + setting).statusCode()).isEqualTo(200);
            server.close();
            server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
            server.start();
            signIn(player, "Maker");
            signIn(partner, "Partner");
            assertThat(post(player, ROOM + query, "start=resume").statusCode()).isEqualTo(201);
            assertThat(post(partner, ROOM + query, "start=yes").statusCode()).isEqualTo(200);
            assertThat(get(partner, ENGINE + query).body()).contains("\"power\":315", "\"lanternReady\":true");
            String answer = "setting=" + setting + "&power=315&message=581";
            assertThat(post(player, LANTERN + query, answer).statusCode()).isEqualTo(200);
            assertThat(post(partner, LANTERN + query, answer).body()).contains("\"lanternLit\":true");
            assertThat(post(player, "/api/builder", "action=publish&code=" + code).statusCode()).isEqualTo(200);
            signIn(stranger, "Stranger");
            assertThat(get(stranger, "/play" + query).statusCode()).isEqualTo(200);
            assertThat(post(player, ROOM + query, "start=yes").body()).contains("\"steps\":0");
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void lighthouseTemplateAllowsReplacementWhenReservedPlayerLeaves(boolean leaveAfterResume) throws Exception {
        signIn(player, "Maker");
        String query = "?mission=" + saveTemplate(template(0));
        assertThat(post(player, "/teams", "name=Builder").statusCode()).isEqualTo(303);
        String teamCode = inviteCode(player);
        try (HttpClient partner = newPlayer(); HttpClient replacement = newPlayer()) {
            signIn(partner, "Partner");
            assertThat(post(partner, "/teams", "code=" + teamCode).statusCode()).isEqualTo(303);
            assertThat(post(player, ROOM + query, "start=yes").statusCode()).isEqualTo(201);
            assertThat(post(partner, ROOM + query, "start=yes").statusCode()).isEqualTo(200);
            assertProgress(post(player, ENGINE + query, "action=open-valve&revision=0"), 1, false);

            server.close();
            server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
            server.start();
            signIn(player, "Maker");
            signIn(partner, "Partner");
            if (leaveAfterResume) {
                assertThat(post(player, ROOM + query, "start=resume").statusCode()).isEqualTo(201);
            }
            assertThat(post(partner, "/teams", "leave=yes").statusCode()).isEqualTo(303);
            signIn(replacement, "Replacement");
            assertThat(post(replacement, "/teams", "code=" + teamCode).statusCode()).isEqualTo(303);
            if (!leaveAfterResume) {
                assertThat(post(player, ROOM + query, "start=resume").statusCode()).isEqualTo(201);
            }

            var joined = post(replacement, ROOM + query, "start=yes");
            assertThat(joined.statusCode()).isEqualTo(200);
            assertThat(joined.body()).contains("\"seat\":1", "\"steps\":1");
        }
    }

    @Test
    void fullAlpsTemplateKeepsTheInvestigationAndUsesEditedNamesAndLuggageCode() throws Exception {
        signIn(player, "Maker");
        var definition = template(1);
        var settings = definition.getAsJsonObject("alps");
        var names = settings.getAsJsonArray("names");
        names.set(4, new com.google.gson.JsonPrimitive("Alex Violet"));
        names.set(6, new com.google.gson.JsonPrimitive("John Snow"));
        names.set(7, new com.google.gson.JsonPrimitive("Peter Green"));
        settings.addProperty("year", "1982");
        settings.addProperty("bagTag", "Z-42");
        settings.addProperty("medical", "Ημικρανία · Αναλγητικό");
        String code = saveTemplate(definition);
        String query = "?mission=" + code;
        String route = "/api/alps/interrogation" + query + "&solo";
        String terminal = "/api/alps/terminal" + query + "&solo";
        var launch = post(player, "/api/custom-mission", "action=start&code=" + code + "&mode=solo");
        assertThat(JsonParser.parseString(launch.body()).getAsJsonObject().get("url").getAsString())
                .isEqualTo("/alps" + query);
        assertThat(get(player, "/alps" + query).body()).contains("action=\"/alps" + query + "\"");
        assertThat(post(player, "/alps" + query, "mode=solo").headers().firstValue("Location"))
                .contains("/alps" + query + "&solo");
        assertThat(get(player, "/alps" + query + "&solo").body()).contains("John Snow", "train-carriages");
        assertThat(get(player, route).body()).contains("Alex Violet").doesNotContain("Peter Green", "1982");
        collectStatements(player, route, false);
        assertThat(post(player, route, "question=simon-access&evidence=clara").statusCode()).isEqualTo(200);
        assertThat(get(player, route).body()).contains("John Snow", "Peter Green", "12/03/1982", "Ημικρανία · Αναλγητικό");
        assertThat(post(player, route, "puzzle=identity&record=B-14&archive=birth,signature,health").statusCode())
                .isEqualTo(200);
        assertThat(post(player, route, "puzzle=examine&record=search-warrant").statusCode()).isEqualTo(200);
        assertThat(post(player, route, "puzzle=examine&record=luggage-transfer-slip").body()).contains("Z-42");
        assertThat(post(player, route, "puzzle=luggage&code=1971").statusCode()).isEqualTo(422);
        assertThat(post(player, route, "puzzle=luggage&code=1982").statusCode()).isEqualTo(200);
        for (String id : List.of("k17-technical-report", "k17-next-of-kin")) {
            assertThat(post(player, route, "puzzle=examine&record=" + id).statusCode()).isEqualTo(200);
        }
        assertThat(post(player, terminal, "action=search&query=Spiez").body()).contains("\"verified\":true");
        assertThat(post(player, terminal, "action=weather").statusCode()).isEqualTo(200);
        assertThat(post(player, terminal, "action=transfer&hour=19&record=cold-office").statusCode()).isEqualTo(200);
        assertThat(post(player, route, "question=vincent-spiez&evidence=spiez-transfer-receipt").statusCode()).isEqualTo(200);
        for (String id : List.of("person-vincent", "passenger-identity", "search-warrant", "k17-technical-report",
                "k17-next-of-kin", "vincent", "spiez-transfer-receipt", "vincent-spiez")) {
            assertThat(post(player, route, "board=pin&id=" + id + "&x=120&y=310").statusCode()).isEqualTo(200);
        }
        for (String pair : List.of("passenger-identity&other=search-warrant", "richard-red&other=k17-technical-report",
                "k17-technical-report&other=k17-next-of-kin", "k17-next-of-kin&other=person-vincent",
                "vincent&other=spiez-transfer-receipt", "spiez-transfer-receipt&other=vincent-spiez",
                "false-alibi&other=person-vincent")) {
            assertThat(post(player, route, "board=link&id=" + pair).statusCode()).isEqualTo(200);
        }
        assertThat(get(player, route).body()).contains("Κύριος ύποπτος: Alex Violet", "Ο John Snow ήταν ο Peter Green");
        assertThat(post(player, route, "report=select&suspect=person-vincent").statusCode()).isEqualTo(200);
        assertThat(report(post(player, route, "report=submit&suspect=person-vincent").body()).has("durationSeconds")).isTrue();
        assertThat(post(player, "/alps", "mode=solo").statusCode()).isEqualTo(303);
        assertThat(get(player, "/api/alps/interrogation?solo").body()).contains("Vincent Violet", "\"findings\":[]")
                .doesNotContain("Alex Violet");
        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        signIn(player, "Maker");
        assertThat(post(player, "/alps" + query, "mode=solo").statusCode()).isEqualTo(303);
        assertThat(report(get(player, route).body()).has("durationSeconds")).isTrue();

        assertThat(post(player, "/api/builder", "action=publish&code=" + code).statusCode()).isEqualTo(200);
        assertThat(post(player, "/teams", "name=Template").statusCode()).isEqualTo(303);
        try (HttpClient partner = newPlayer()) {
            signIn(partner, "Partner");
            assertThat(post(partner, "/teams", "code=" + inviteCode(player)).statusCode()).isEqualTo(303);
            assertThat(post(player, "/alps" + query, "role=INTERROGATOR").statusCode()).isEqualTo(303);
            assertThat(post(partner, "/alps" + query, "role=DETECTIVE").statusCode()).isEqualTo(303);
            assertThat(post(player, "/alps" + query, "mode=team").statusCode()).isEqualTo(303);
            String shared = "/api/alps/interrogation" + query;
            assertThat(post(partner, shared, "question=bruce").statusCode()).isEqualTo(403);
            assertThat(post(player, shared, "question=bruce").statusCode()).isEqualTo(200);
            assertThat(get(partner, shared).body()).contains("Είδα τον Snow να πηγαίνει");
            assertThat(get(player, route).statusCode()).isEqualTo(403);
        }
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
    void failedAlpsSaveLeavesTheFindingAvailableToRetry() throws Exception {
        signIn(player, "Interrogator");
        assertThat(post(player, "/alps", "mode=solo").statusCode()).isEqualTo(303);
        String route = "/api/alps/interrogation?solo";
        Path database = temporaryDirectory.resolve("escapehub.db");
        Path displaced = Files.move(database, temporaryDirectory.resolve("displaced.db"));
        Files.createDirectory(database);
        try {
            assertThat(post(player, route, "question=bruce").statusCode()).isEqualTo(503);
            assertThat(get(player, route).body()).contains("\"findings\":[]");
        } finally {
            Files.delete(database);
            Files.move(displaced, database);
        }
        assertThat(post(player, route, "question=bruce").statusCode()).isEqualTo(200);
        restartAlps(List.of(player));
        assertThat(post(player, route, "question=bruce").statusCode()).isEqualTo(409);
    }

    @ParameterizedTest
    @CsvSource({"1", "2", "3", "4"})
    void alpineInvestigationUnlocksEachStageAndSharesFindings(int players) throws Exception {
        String mode = players == 1 ? "?solo" : "";
        String route = "/api/alps/interrogation" + mode;
        String terminal = "/api/alps/terminal" + mode;
        String comparison = "puzzle=identity&record=B-14&archive=birth%2Csignature%2Chealth";
        String luggage = "puzzle=luggage&code=1971";
        assertThat(get(player, route).statusCode()).isEqualTo(401);
        signIn(player, "Interrogator");
        try (HttpClient detective = newPlayer(); HttpClient analyst = newPlayer();
             HttpClient archivist = newPlayer(); HttpClient outsider = newPlayer()) {
            if (players == 1) {
                post(player, "/alps", "mode=solo");
            } else {
                post(player, "/teams", "name=Watch");
                String invite = inviteCode(player);
                post(player, "/alps", "role=INTERROGATOR");
                joinAlps(detective, "Detective", invite, "DETECTIVE");
                if (players >= 3) {
                    joinAlps(analyst, "Analyst", invite, "ANALYST");
                }
                if (players == 4) {
                    joinAlps(archivist, "Archivist", invite, "FORENSICS");
                }
                assertThat(post(player, "/alps", "mode=team").statusCode()).isEqualTo(303);
            }
            HttpClient identityPlayer = players == 1 ? player : detective;
            HttpClient terminalPlayer = players < 3 ? player : analyst;
            HttpClient luggagePlayer = switch (players) {
                case 2 -> detective;
                case 4 -> archivist;
                default -> player;
            };

            signIn(outsider, "Outsider");
            assertThat(get(outsider, route).statusCode()).isEqualTo(403);
            assertThat(get(player, route).body()).contains("Bruce Blue", "Clara Crimson", "Greta Grey",
                    "Oliver Olive", "Vincent Violet", "Simon Silver", "\"findings\":[]")
                    .doesNotContain("Richard Red", "Vera Violet", "1971", "simon-access", "vincent-spiez");
            assertThat(post(player, route, "board=pin&id=vincent&x=0&y=0").statusCode()).isEqualTo(403);
            assertThat(post(identityPlayer, route, comparison).statusCode()).isEqualTo(403);
            assertThat(post(luggagePlayer, route, luggage).statusCode()).isEqualTo(403);
            assertThat(post(terminalPlayer, terminal, "action=search&query=Spiez").statusCode()).isEqualTo(403);
            if (players > 1) {
                assertThat(post(detective, route, "question=bruce").statusCode()).isEqualTo(403);
            }
            var roster = com.google.gson.JsonParser.parseString(get(player, route).body())
                    .getAsJsonObject().getAsJsonArray("questions");
            var questionCounts = new java.util.HashMap<String, Long>();
            for (var question : roster) {
                String npc = question.getAsJsonObject().get("npcId").getAsString();
                questionCounts.merge(npc, 1L, Long::sum);
            }
            assertThat(questionCounts.values()).hasSize(6).containsOnly(3L);
            assertThat(post(player, route, "question=bruce-arrival").body())
                    .contains("Δεν πρόσεξα ποιος ανέβηκε τότε.", "\"findings\":[]");
            assertThat(post(player, route, "question=bruce-company").body()).contains("\"findings\":[]");
            assertThat(post(player, route, "question=unknown").statusCode()).isEqualTo(400);
            assertThat(post(player, route, "question=simon-access&evidence=clara").statusCode()).isEqualTo(400);
            collectStatements(player, route, players % 2 == 0);
            var team = List.of(player, detective, analyst, archivist).subList(0, players);
            restartAlps(team);
            assertThat(get(player, route).body()).contains("simon-access");
            assertThat(post(player, route, "question=clara").statusCode()).isEqualTo(409);
            assertThat(post(player, route, "question=simon-access&evidence=unknown").statusCode()).isEqualTo(400);
            assertThat(post(player, route, "question=simon-access&evidence=bruce").body())
                    .contains("Αυτό δεν δείχνει ότι άνοιξα την πόρτα.").doesNotContain("πάρει το φάρμακό");
            assertThat(post(player, route, "question=simon-access&evidence=clara").body())
                    .contains("Του άνοιξα για να πάρει το φάρμακό του. Δεν κατέγραψα την επίσκεψη.");

            assertThat(get(identityPlayer, route).body()).contains("William White", "Richard Red", "Άσθμα");
            if (players > 1) {
                assertThat(post(player, route, comparison).statusCode()).isEqualTo(403);
                assertThat(get(player, route).body()).doesNotContain("Richard Red");
            }
            assertThat(post(identityPlayer, route, "puzzle=examine&record=luggage-transfer-slip").statusCode())
                    .isEqualTo(403);
            assertThat(post(identityPlayer, route, comparison.replace("B-14", "C-27")).statusCode()).isEqualTo(422);
            assertThat(post(identityPlayer, route, comparison.replace("signature", "birth")).statusCode()).isEqualTo(422);
            assertThat(post(identityPlayer, route, comparison).body())
                    .contains("passenger-identity", "\"identitySolved\":true")
                    .doesNotContain("search-warrant", "luggage-transfer-slip");
            assertThat(post(luggagePlayer, route, luggage).statusCode()).isEqualTo(403);
            assertThat(post(identityPlayer, route, "puzzle=examine&record=search-warrant").statusCode()).isEqualTo(200);
            assertThat(post(identityPlayer, route, "puzzle=examine&record=luggage-transfer-slip").body())
                    .contains("Απόκομμα αποσκευής");
            if (players == 4) {
                assertThat(post(detective, route, luggage).statusCode()).isEqualTo(403);
                assertThat(post(archivist, terminal, "action=search&query=Spiez").statusCode()).isEqualTo(403);
            }
            for (int attempt = 1; attempt <= 3; attempt++) {
                if (attempt == 3 && players <= 2) {
                    restartAlps(team);
                    assertThat(get(luggagePlayer, route).body()).contains(
                            "\"identitySolved\":true", "\"canOpenLuggage\":true", "\"codeHint\":false");
                }
                var wrong = post(luggagePlayer, route, "puzzle=luggage&code=4827");
                assertThat(wrong.statusCode()).isEqualTo(422);
                assertThat(wrong.body()).contains("\"codeHint\":" + (attempt >= 3)).doesNotContain("Vera Violet");
            }
            assertThat(post(luggagePlayer, route, luggage).body()).contains("\"luggageSolved\":true")
                    .doesNotContain("Vera Violet");
            assertThat(post(luggagePlayer, route, "puzzle=examine&record=k17-technical-report").body())
                    .contains("Ευθύνη Richard").doesNotContain("Η Vera ήταν η αδελφή μου");
            assertThat(post(terminalPlayer, terminal, "action=search&query=Spiez").statusCode()).isEqualTo(403);
            assertThat(post(luggagePlayer, route, "puzzle=examine&record=k17-next-of-kin").body())
                    .contains("Η Vera ήταν η αδελφή μου. Γνωρίζω από την έρευνα");

            assertThat(post(terminalPlayer, terminal, "action=weather").statusCode()).isEqualTo(422);
            assertThat(post(terminalPlayer, terminal, "action=search&query=spiz").body())
                    .contains("\"verified\":false");
            assertThat(post(terminalPlayer, terminal, "action=weather").statusCode()).isEqualTo(422);
            assertThat(post(terminalPlayer, terminal, "action=search&query=sPiEZ").body())
                    .contains("\"source\":\"archive\"", "\"verified\":true", "\"station\":\"Spiez\"");
            String transfer = "action=transfer&hour=19&record=cold-office";
            assertThat(post(terminalPlayer, terminal, transfer).statusCode()).isEqualTo(422);
            assertThat(post(terminalPlayer, terminal, "action=weather").body())
                    .contains("\"source\":\"archive\"", "-1.9,-3.1,-3.5");
            assertThat(post(terminalPlayer, terminal, "action=temperature&hour=20").statusCode()).isEqualTo(422);
            assertThat(get(luggagePlayer, route).body()).contains("\"coldTemperatureFound\":false");
            assertThat(post(terminalPlayer, terminal, "action=temperature&hour=19").statusCode()).isEqualTo(200);
            assertThat(get(luggagePlayer, route).body()).contains("\"coldTemperatureFound\":true")
                    .doesNotContain("spiez-transfer-receipt", "vincent-spiez");
            if (players > 2) {
                restartAlps(team);
                assertThat(get(terminalPlayer, route).body()).contains(
                        "\"stationVerified\":true", "\"coldTemperatureFound\":true", "\"luggageSolved\":true");
            }
            assertThat(post(terminalPlayer, terminal, transfer.replace("19", "20")).statusCode()).isEqualTo(422);
            assertThat(post(terminalPlayer, terminal, transfer.replace("cold-office", "standard-train")).statusCode())
                    .isEqualTo(422);
            assertThat(post(terminalPlayer, terminal, transfer).statusCode()).isEqualTo(200);
            assertThat(post(terminalPlayer, terminal, transfer).statusCode()).isEqualTo(409);
            assertThat(post(player, route, "question=vincent-spiez&evidence=clara").body())
                    .doesNotContain("Βγήκα για να πάρω");
            assertThat(post(player, route, "question=vincent-spiez&evidence=spiez-transfer-receipt").body())
                    .contains("Βγήκα για να πάρω τα γυαλιά μου. Μετά γύρισα στη θέση μου.");
            var state = get(luggagePlayer, route).body();
            assertThat(state.substring(state.indexOf("\"findings\"")))
                    .containsSubsequence("simon-access", "passenger-identity",
                            "search-warrant", "luggage-transfer-slip", "k17-technical-report", "k17-next-of-kin",
                            "spiez-transfer-receipt", "vincent-spiez")
                    .doesNotContain("timeline", "σπρώχνει", "συνοδός");
            assertThat(state).contains("\"cards\":{}", "\"connections\":[]", "\"accusationUnlocked\":false");
            signIn(outsider, "Outsider");
            assertThat(post(outsider, route, "board=pin&id=vincent&x=0&y=0").statusCode()).isEqualTo(403);
            assertThat(post(player, route, "report=submit&suspect=person-vincent").statusCode()).isEqualTo(403);
            assertThat(report(state)).isNull();
            exerciseEvidenceBoard(route, identityPlayer);
            var completed = exerciseAlpsReport(route, team, outsider);
            restartAndCheckBoard(route, team, completed);
        }
    }

    private void exerciseEvidenceBoard(String route, HttpClient partner) throws Exception {
        assertThat(post(player, route, "board=pin&id=unknown&x=0&y=0").statusCode()).isEqualTo(422);
        assertThat(post(player, route, "board=pin&id=vincent&x=1001&y=0").statusCode()).isEqualTo(400);
        var initial = get(player, route).body();
        assertThat(initial).contains("person-bruce", "person-clara", "person-greta", "person-oliver",
                "person-vincent", "person-simon", "\"notes\":[]").doesNotContain("main-suspect");
        var firstPin = player.sendAsync(formRequest(route, "board=pin&id=person-vincent&x=120&y=310"),
                HttpResponse.BodyHandlers.ofString());
        var secondPin = partner.sendAsync(formRequest(route, "board=pin&id=person-clara&x=120&y=310"),
                HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(firstPin.get().statusCode(), secondPin.get().statusCode())).containsExactly(200, 200);
        var shared = JsonParser.parseString(get(partner, route).body()).getAsJsonObject()
                .getAsJsonObject("board").getAsJsonObject("cards");
        assertThat(shared.keySet()).containsExactlyInAnyOrder("person-vincent", "person-clara");
        for (String id : List.of("passenger-identity", "search-warrant", "k17-technical-report",
                "k17-next-of-kin", "vincent", "spiez-transfer-receipt", "vincent-spiez")) {
            assertThat(post(player, route, "board=pin&id=" + id + "&x=120&y=310").statusCode()).isEqualTo(200);
        }
        assertThat(post(partner, route, "board=pin&id=vincent&x=0&y=0").statusCode()).isEqualTo(409);
        assertThat(post(partner, route, "board=link&id=vincent&other=person-clara").statusCode()).isEqualTo(422);
        assertThat(post(partner, route, "board=link&id=vincent&other=vincent").statusCode()).isEqualTo(422);
        assertThat(post(partner, route, "board=link&id=k17-technical-report&other=richard-red").statusCode())
                .isEqualTo(422);
        var first = player.sendAsync(formRequest(route, "board=link&id=passenger-identity&other=search-warrant"),
                HttpResponse.BodyHandlers.ofString());
        var reverse = partner.sendAsync(formRequest(route, "board=link&id=search-warrant&other=passenger-identity"),
                HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(first.get().statusCode(), reverse.get().statusCode())).containsExactlyInAnyOrder(200, 409);
        assertThat(post(partner, route, "board=link&id=richard-red&other=k17-technical-report").body())
                .contains("vera-responsibility");
        assertThat(post(partner, route, "board=link&id=k17-technical-report&other=k17-next-of-kin").body())
                .doesNotContain("\"id\":\"motive\"");
        assertThat(post(partner, route, "board=link&id=k17-next-of-kin&other=person-vincent").body())
                .contains("\"id\":\"motive\"");
        assertThat(post(partner, route, "board=link&id=vincent&other=spiez-transfer-receipt").body())
                .contains("\"accusationUnlocked\":false").doesNotContain("\"id\":\"false-alibi\"");
        assertThat(post(partner, route, "board=link&id=spiez-transfer-receipt&other=vincent-spiez").body())
                .contains("\"id\":\"false-alibi\"", "\"accusationUnlocked\":false");
        assertThat(post(player, route, "board=link&id=vincent&other=vincent-spiez").statusCode()).isEqualTo(409);
        assertThat(post(partner, route, "board=link&id=false-alibi&other=person-vincent").body())
                .contains("\"accusationUnlocked\":true", "main-suspect");
        assertThat(post(player, route, "board=link&id=person-vincent&other=motive").statusCode()).isEqualTo(200);
        assertThat(post(partner, route, "board=link&id=motive&other=person-vincent").statusCode()).isEqualTo(409);
        assertThat(post(partner, route, "board=unlink&id=motive&other=person-vincent").body())
                .contains("\"accusationUnlocked\":true", "main-suspect");
        assertThat(post(partner, route, "board=unlink&id=vincent-spiez&other=spiez-transfer-receipt").body())
                .contains("\"accusationUnlocked\":false").doesNotContain("main-suspect", "\"id\":\"false-alibi\"");
        assertThat(post(player, route, "board=link&id=vincent-spiez&other=spiez-transfer-receipt").body())
                .contains("\"id\":\"false-alibi\"", "\"accusationUnlocked\":false");
        assertThat(post(player, route, "board=link&id=person-vincent&other=false-alibi").statusCode()).isEqualTo(200);
        assertThat(post(partner, route, "board=remove&id=search-warrant").body())
                .doesNotContain("richard-red", "vera-responsibility", "main-suspect");
        assertThat(post(partner, route, "board=pin&id=search-warrant&x=140&y=310").statusCode()).isEqualTo(200);
        assertThat(post(partner, route, "board=link&id=passenger-identity&other=search-warrant").statusCode())
                .isEqualTo(200);
        assertThat(post(partner, route, "board=link&id=richard-red&other=k17-technical-report").statusCode())
                .isEqualTo(200);
        assertThat(post(partner, route, "board=move&id=vincent&x=278&y=467").statusCode()).isEqualTo(200);
        assertRestoredBoard(get(player, route).body());
    }

    private JsonObject exerciseAlpsReport(String route, List<HttpClient> team, HttpClient outsider) throws Exception {
        var partner = team.getLast();
        assertThat(get(partner, route).body()).contains("Ο William White ήταν ο Richard Red.");
        assertThat(post(outsider, route, "report=select&suspect=person-vincent").statusCode()).isEqualTo(403);
        assertThat(post(partner, route, "report=select&suspect=unknown").statusCode()).isEqualTo(422);
        String wrong = "person-bruce";
        assertThat(post(partner, route, "report=select&suspect=" + wrong).statusCode()).isEqualTo(200);
        for (int attempt = 0; attempt < 4; attempt++) {
            var result = post(player, route, "report=submit&suspect=" + wrong);
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(report(result.body()).get("needsReview").getAsBoolean()).isTrue();
            assertThat(report(result.body()).has("durationSeconds")).isFalse();
        }
        for (var member : team) {
            var shared = report(get(member, route).body());
            assertThat(shared.get("suspect").getAsString()).isEqualTo(wrong);
            assertThat(shared.get("needsReview").getAsBoolean()).isTrue();
        }

        assertThat(post(partner, route, "report=select&suspect=person-vincent").statusCode()).isEqualTo(200);
        assertThat(post(player, route, "report=submit&suspect=" + wrong).statusCode()).isEqualTo(409);
        assertThat(post(player, route, "board=unlink&id=false-alibi&other=person-vincent").statusCode())
                .isEqualTo(200);
        String submit = "report=submit&suspect=person-vincent";
        assertThat(post(player, route, submit).statusCode()).isEqualTo(403);
        assertThat(post(partner, route, "board=link&id=false-alibi&other=person-vincent").statusCode())
                .isEqualTo(200);
        var first = player.sendAsync(formRequest(route, submit), HttpResponse.BodyHandlers.ofString());
        var second = partner.sendAsync(formRequest(route, submit), HttpResponse.BodyHandlers.ofString());

        assertThat(first.get().statusCode()).isEqualTo(200);
        assertThat(second.get().statusCode()).isEqualTo(200);
        var completed = report(first.get().body());
        assertThat(completed.get("suspect").getAsString()).isEqualTo("person-vincent");
        assertThat(completed.get("durationSeconds").getAsLong()).isPositive();
        assertThat(report(second.get().body())).isEqualTo(completed);
        for (var member : team) {
            assertThat(report(get(member, route).body())).isEqualTo(completed);
        }
        return completed;
    }

    private void restartAlps(List<HttpClient> team) throws Exception {
        server.close();
        server = new DemoServer(0, temporaryDirectory.resolve("escapehub.db"));
        server.start();
        List<String> names = List.of("Interrogator", "Detective", "Analyst", "Archivist");
        List<String> roles = List.of("INTERROGATOR", "DETECTIVE", "ANALYST", "FORENSICS");
        for (int i = 0; i < team.size(); i++) {
            signIn(team.get(i), names.get(i));
            if (team.size() > 1) {
                assertThat(post(team.get(i), "/alps", "role=" + roles.get(i)).statusCode()).isEqualTo(303);
            }
        }
        String mode = team.size() == 1 ? "solo" : "team";
        assertThat(post(player, "/alps", "mode=" + mode).statusCode()).isEqualTo(303);
    }

    private void restartAndCheckBoard(String route, List<HttpClient> team, JsonObject completed) throws Exception {
        restartAlps(team);
        for (var member : team) {
            String state = get(member, route).body();
            assertRestoredBoard(state);
            assertThat(report(state)).isEqualTo(completed);
        }
    }

    private static JsonObject report(String state) {
        return JsonParser.parseString(state).getAsJsonObject().getAsJsonObject("report");
    }

    private static void assertRestoredBoard(String body) {
        assertThat(body).contains("\"vincent\":{\"x\":278,\"y\":467}", "\"accusationUnlocked\":true",
                "vera-responsibility", "Κίνητρο", "Ψεύτικο άλλοθι", "Κύριος ύποπτος: Vincent Violet");
    }

    private void joinAlps(HttpClient member, String username, String invite, String role) throws Exception {
        signIn(member, username);
        assertThat(post(member, "/teams", "code=" + invite).statusCode()).isEqualTo(303);
        assertThat(post(member, "/alps", "role=" + role).statusCode()).isEqualTo(303);
    }

    private void collectStatements(HttpClient interrogator, String route, boolean reverse) throws Exception {
        var suspects = List.of("bruce", "clara", "greta", "oliver", "vincent", "simon");
        for (String suspect : reverse ? suspects.reversed() : suspects) {
            assertThat(post(interrogator, route, "question=" + suspect).statusCode()).isEqualTo(200);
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
        post(player, "/alps", "mode=solo");
        String route = "/api/alps/interrogation?solo";
        String terminal = "/api/alps/terminal?solo";
        collectStatements(player, route, false);
        post(player, route, "question=simon-access&evidence=clara");
        post(player, route, "puzzle=identity&record=B-14&archive=birth%2Csignature%2Chealth");
        post(player, route, "puzzle=examine&record=luggage-transfer-slip");
        post(player, route, "puzzle=luggage&code=1971");
        post(player, route, "puzzle=examine&record=k17-technical-report");
        post(player, route, "puzzle=examine&record=k17-next-of-kin");

        var pending = player.sendAsync(formRequest(terminal, "action=search&query=Spiez"),
                HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(requested.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(get(player, route).statusCode()).isEqualTo(200);
            assertThat(post(player, "/logout", "confirm=yes").statusCode()).isEqualTo(303);
        } finally {
            release.countDown();
        }
        assertThat(pending.get().statusCode()).isEqualTo(409);
        signIn(player, "Analyst");
        assertThat(post(player, terminal, "action=weather").statusCode()).isEqualTo(422);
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
