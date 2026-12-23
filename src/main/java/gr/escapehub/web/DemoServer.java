package gr.escapehub.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import gr.escapehub.account.Account;
import gr.escapehub.account.AccountRegistry;
import gr.escapehub.account.CustomMissionStore;
import gr.escapehub.account.ShiftStore;
import gr.escapehub.account.TeamRegistry;
import gr.escapehub.mission.AlpsInvestigation;
import gr.escapehub.mission.CustomMission;
import gr.escapehub.mission.TemplateSettings;
import gr.escapehub.mission.AlpsLobby;
import gr.escapehub.mission.AlpsPuzzles;
import gr.escapehub.mission.AlpsLobby.Role;
import gr.escapehub.mission.ArchivePuzzle;
import gr.escapehub.mission.MissionDefinition;
import gr.escapehub.mission.MissionDefinition.PuzzleType;
import gr.escapehub.mission.MissionProgress;
import gr.escapehub.mission.RadioPuzzle;
import gr.escapehub.mission.SequentialPuzzle;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

public final class DemoServer implements AutoCloseable {
    private static final int MAX_ROOMS = 64;
    private static final Duration LOGIN_LIFETIME = Duration.ofHours(8);
    private static final int LOGIN_ATTEMPTS_PER_MINUTE = 30;
    private static final String LOGIN_COOKIE = "escapehub-account";
    private static final String LOGIN_FOR_MISSION = "/login?next=play";
    private static final int MAX_FORM_BYTES = 512;
    private static final Set<String> ENGINE_CONTROLS = Set.copyOf(TemplateSettings.CONTROLS);
    private static final Map<String, String> ASSETS = Map.ofEntries(
            Map.entry("/", "catalog.html"), Map.entry("/play", "index.html"),
            Map.entry("/style.css", "style.css"), Map.entry("/app.js", "app.js"),
            Map.entry("/builder", "builder.html"), Map.entry("/builder.js", "builder.js"),
            Map.entry("/register", "register.html"), Map.entry("/register.js", "register.js"),
            Map.entry("/lighthouse.png", "lighthouse.png"), Map.entry("/alps-train.webp", "alps-train.webp"),
            Map.entry("/alps-train.mp4", "alps-train.mp4"), Map.entry("/alps-train.js", "alps-train.js"),
            Map.entry("/fonts/GFSDidot-Regular.ttf", "fonts/GFSDidot-Regular.ttf"),
            Map.entry("/fonts/GFSNeohellenic.ttf", "fonts/GFSNeohellenic.ttf"));
    private final HttpServer server;
    private final ArchiveWeather weather;
    private final AlpsArchiveClient alpsArchive;
    private static final com.google.gson.Gson TERMINAL_JSON = new com.google.gson.Gson();
    private final MissionDefinition lighthouse;
    private final MissionDefinition alps;
    private final Map<String, AlpsLobby> alpsTeams = new HashMap<>();
    private final Map<String, AlpsInvestigation> alpsSolo = new HashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Room> rooms = new HashMap<>();
    private final Map<String, RoomSeat> seatsByUsername = new HashMap<>();
    private final Map<String, LoginSession> loginSessions = new HashMap<>();
    private final Map<InetAddress, LoginWindow> loginWindows = new HashMap<>();
    private final AccountRegistry accounts;
    private final TeamRegistry teams;
    private final GameScope originalGame;
    private final CustomMissionStore customMissions;
    private final List<CustomMission> builderTemplates;

    public DemoServer(int port) throws IOException {
        this("127.0.0.1", port, ArchiveWeather.snapshot(), databaseFile(), legacyAccountFile(), new AlpsArchiveClient(false));
    }

    DemoServer(int port, Path databaseFile) throws IOException {
        this("127.0.0.1", port, ArchiveWeather.snapshot(), databaseFile, databaseFile.resolveSibling("accounts.tsv"),
                new AlpsArchiveClient(false));
    }

    DemoServer(int port, Path databaseFile, AlpsArchiveClient alpsArchive) throws IOException {
        this("127.0.0.1", port, ArchiveWeather.snapshot(), databaseFile,
                databaseFile.resolveSibling("accounts.tsv"), alpsArchive);
    }

    private DemoServer(String bindAddress, int port, ArchiveWeather weather, Path databaseFile, Path legacyFile,
                       AlpsArchiveClient alpsArchive)
            throws IOException {
        var catalog = loadMissionCatalog();
        lighthouse = catalog.get("lighthouse");
        alps = catalog.get("elvetikes-alpeis");
        // Lighthouse handlers assign clues to two fixed seats and support these three paths.
        if (alps == null || lighthouse == null || lighthouse.minPlayers() != 2 || lighthouse.maxPlayers() != 2
                || !Set.copyOf(lighthouse.paths()).equals(Set.of(
                        new MissionDefinition.Path("archive", PuzzleType.ARCHIVE),
                        new MissionDefinition.Path("engine-room", PuzzleType.SEQUENTIAL),
                        new MissionDefinition.Path("radio", PuzzleType.RADIO)))) {
            throw new IOException("Missing Alps definition or incompatible Lighthouse definition");
        }
        accounts = new AccountRegistry(databaseFile, legacyFile);
        teams = new TeamRegistry(accounts);
        originalGame = new GameScope("", null, new ShiftStore(accounts));
        customMissions = new CustomMissionStore(accounts);
        builderTemplates = List.of(
                new CustomMission("lighthouse", "Το τελευταίο σήμα", "Ερευνήστε τον απομονωμένο φάρο.",
                        "Το σήμα αποκαταστάθηκε!", List.of(), TemplateSettings.LIGHTHOUSE, null),
                new CustomMission("alps", alps.title(), "Ερευνήστε μια μυστηριώδη υπόθεση σε ένα νυχτερινό τρένο.",
                        "Η υπόθεση έκλεισε", List.of(), null, TemplateSettings.ALPS));
        this.weather = weather;
        this.alpsArchive = alpsArchive;
        server = HttpServer.create(new InetSocketAddress(bindAddress, port), 0);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }

    private static Map<String, MissionDefinition> loadMissionCatalog() throws IOException {
        try (var source = DemoServer.class.getResourceAsStream("/missions/catalog.properties")) {
            if (source == null) {
                throw new IOException("Missing mission catalog");
            }
            return MissionDefinition.loadCatalog(new InputStreamReader(source, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid mission catalog", invalid);
        }
    }

    public void start() {
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static Path databaseFile() {
        String configured = System.getenv("ESCAPEHUB_DB_FILE");
        String legacy = System.getenv("ESCAPEHUB_ACCOUNTS_FILE");
        if (configured != null) {
            return Path.of(configured);
        }
        return legacy == null ? Path.of(".data", "escapehub.db") : Path.of(legacy).resolveSibling("escapehub.db");
    }

    private static Path legacyAccountFile() {
        String configured = System.getenv("ESCAPEHUB_ACCOUNTS_FILE");
        return configured == null ? databaseFile().resolveSibling("accounts.tsv") : Path.of(configured);
    }

    public static void main(String[] args) throws IOException {
        String bindAddress = System.getenv().getOrDefault("ESCAPEHUB_BIND_ADDRESS", "127.0.0.1");
        boolean liveArchive = Boolean.parseBoolean(System.getenv("ESCAPEHUB_LIVE_ARCHIVE"));
        ArchiveWeather weather = ArchiveWeather.load(liveArchive);
        DemoServer demo = new DemoServer(bindAddress, args.length == 0 ? 8080 : Integer.parseInt(args[0]),
                weather, databaseFile(), legacyAccountFile(),
                new AlpsArchiveClient(!"false".equalsIgnoreCase(System.getenv("ESCAPEHUB_ALPS_LIVE"))));
        Runtime.getRuntime().addShutdownHook(new Thread(demo::close));
        demo.start();
        System.out.println("EscapeHub: " + demo.url());
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            String path = exchange.getRequestURI().getPath();
            exchange.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; form-action 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; frame-src "
                            + (path.equals("/play") ? "https://www.wikidata.org" : "'none'"));
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && query.startsWith("mission=")) {
                if (path.equals("/api/alps/terminal")) {
                    GameScope scope;
                    synchronized (this) {
                        scope = templateScope(exchange, path, query);
                    }
                    if (scope != null) {
                        route(exchange, path, scope);
                    }
                } else {
                    synchronized (this) {
                        var scope = templateScope(exchange, path, query);
                        if (scope != null) {
                            route(exchange, path, scope);
                        }
                    }
                }
            } else {
                route(exchange, path, originalGame);
            }
        }
    }

    private record GameScope(String code, CustomMission copy, ShiftStore store) {
        String key(String id) {
            return code.isEmpty() ? id : code + ":" + id;
        }

        String url(String path) {
            if (code.isEmpty()) {
                return path;
            }
            return path.replace("?solo", "") + "?mission=" + code + (path.endsWith("?solo") ? "&solo" : "");
        }

        TemplateSettings.Lighthouse lighthouseSettings() {
            return copy == null ? TemplateSettings.LIGHTHOUSE : copy.lighthouse();
        }

        TemplateSettings.Alps alpsSettings() {
            return copy == null ? TemplateSettings.ALPS : copy.alps();
        }
    }

    private boolean canPlayTemplate(CustomMissionStore.Saved saved, String username) throws IOException {
        if (saved.published() || saved.owner().equals(username)) {
            return true;
        }
        var ownerTeam = teams.forMember(saved.owner());
        return ownerTeam.isPresent() && teams.forMember(username)
                .map(team -> team.code().equals(ownerTeam.orElseThrow().code())).orElse(false);
    }

    private GameScope templateScope(HttpExchange exchange, String path, String query) throws IOException {
        String username = signedInUsername(exchange);
        if (username == null) {
            respond(exchange, 401, "text/plain", "Sign in before playing");
            return null;
        }
        if (!query.matches("mission=[0-9A-F]{12}(&solo)?")) {
            respond(exchange, 400, "text/plain", "Invalid mission code");
            return null;
        }
        String code = query.substring(8, 20);
        try {
            var saved = customMissions.find(code);
            if (saved != null && canPlayTemplate(saved, username)) {
                var copy = saved.definition();
                boolean lighthousePath = Set.of("/play", "/api/room", "/api/engine-room", "/api/radio",
                        "/api/archive", "/api/lantern").contains(path);
                boolean alpsPath = Set.of("/alps", "/api/alps/terminal", "/api/alps/interrogation").contains(path);
                if (lighthousePath && copy.lighthouse() != null || alpsPath && copy.alps() != null) {
                    return new GameScope(code, copy, new ShiftStore(accounts, customMissions, code));
                }
            }
            respond(exchange, 404, "text/plain", "Mission unavailable");
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Mission unavailable");
        }
        return null;
    }

    private static boolean soloGame(HttpExchange exchange) {
        String query = exchange.getRequestURI().getRawQuery();
        return "solo".equals(query) || query != null && query.endsWith("&solo");
    }

    private void route(HttpExchange exchange, String path, GameScope scope) throws IOException {
        String method = exchange.getRequestMethod();
        if (path.equals("/login")) {
            login(exchange, method);
        } else if (path.equals("/logout")) {
            logout(exchange, method);
        } else if (path.equals("/teams")) {
            teamsPage(exchange, method);
        } else if (path.equals("/alps")) {
            alpsPage(exchange, method, scope);
        } else if (path.equals("/api/builder")) {
            builderApi(exchange, method);
        } else if (path.equals("/api/custom-mission")) {
            customMissionApi(exchange, method);
        } else if (path.equals("/api/alps/terminal")) {
            alpsTerminal(exchange, method, scope);
        } else if (path.equals("/api/alps/interrogation")) {
            alpsInterrogation(exchange, method, scope);
        } else if (path.equals("/api/room")) {
            enterRoom(exchange, method, scope);
        } else if (path.equals("/api/accounts")) {
            registerAccount(exchange, method);
        } else if (path.equals("/api/engine-room")) {
            engineRoom(exchange, method, scope);
        } else if (path.equals("/api/radio")) {
            radio(exchange, method, scope);
        } else if (path.equals("/api/archive")) {
            archive(exchange, method, scope);
        } else if (path.equals("/api/lantern")) {
            lantern(exchange, method, scope);
        } else if (ASSETS.containsKey(path)) {
            if (!method.equals("GET")) {
                methodNotAllowed(exchange, "GET");
                return;
            }
            if (path.equals("/builder") && signedInUsername(exchange) == null) {
                redirect(exchange, "/login");
                return;
            }
            if (path.equals("/play")) {
                String username = signedInUsername(exchange);
                if (username == null) {
                    redirect(exchange, LOGIN_FOR_MISSION);
                    return;
                }
                String teamName;
                try {
                    teamName = teams.forMember(username).map(TeamRegistry.Team::name)
                            .orElse("Δεν ανήκεις ακόμη σε ομάδα");
                } catch (IOException storageFailure) {
                    respond(exchange, 503, "text/plain", "Teams unavailable");
                    return;
                }
                var substitutions = new LinkedHashMap<String, String>();
                if (scope.copy() != null) {
                    substitutions.put("Το τελευταίο σήμα", escapeHtml(scope.copy().title()));
                }
                substitutions.put("{{team-name}}", escapeHtml(teamName));
                renderPage(exchange, "index.html", 200, substitutions);
                return;
            }
            if (path.equals("/")) {
                catalog(exchange, signedInUsername(exchange));
                return;
            }
            if (path.equals("/register")) {
                renderPage(exchange, "register.html", 200, Map.of(
                        "{{login-url}}", returnsToMission(exchange) ? LOGIN_FOR_MISSION : "/login"));
                return;
            }
            String type = switch (path) {
                case "/style.css" -> "text/css";
                case "/app.js", "/register.js", "/alps-train.js", "/builder.js" -> "text/javascript";
                case "/lighthouse.png" -> "image/png";
                case "/alps-train.webp" -> "image/webp";
                case "/alps-train.mp4" -> "video/mp4";
                case "/fonts/GFSDidot-Regular.ttf", "/fonts/GFSNeohellenic.ttf" -> "font/ttf";
                default -> "text/html";
            };
            try (var resource = DemoServer.class.getResourceAsStream("/web/" + ASSETS.get(path))) {
                if (resource == null) {
                    respond(exchange, 404, "text/plain", "Not found");
                } else {
                    respond(exchange, 200, type, resource.readAllBytes());
                }
            }
        } else {
            respond(exchange, 404, "text/plain", "Not found");
        }
    }

    private void registerAccount(HttpExchange exchange, String method) throws IOException {
        if (!method.equals("POST")) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        if (!form.keySet().equals(Set.of("username", "password"))) {
            respond(exchange, 400, "text/plain", "Username and password required");
            return;
        }
        AccountRegistry.RegistrationResult result;
        try {
            result = accounts.register(form.get("username"), form.get("password"));
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Account storage unavailable");
            return;
        }
        if (!result.created()) {
            switch (result.error()) {
                case DUPLICATE_USERNAME -> respond(exchange, 409, "text/plain", "Username already exists");
                case INVALID_USERNAME -> respond(exchange, 400, "text/plain", "Invalid username");
                case INVALID_PASSWORD -> respond(exchange, 400, "text/plain", "Invalid password");
            }
            return;
        }
        signIn(exchange, result.account().username());
        respond(exchange, 201, "application/json", "{\"username\":" + Room.quote(result.account().username()) + "}");
    }

    private void catalog(HttpExchange exchange, String username) throws IOException {
        // Registered usernames contain only ASCII letters, digits, hyphens and underscores.
        String navigation = username == null
                ? """
                  <a class="text-button" href="/login">Σύνδεση</a>
                  <a class="text-button" href="/register">Δημιούργησε λογαριασμό</a>
                  """
                : """
                  <span>%s</span>
                  <a class="text-button" href="/teams">Ομάδα</a>
                  <form action="/logout" method="post">
                    <button class="text-button" name="confirm" value="yes">Αποσύνδεση</button>
                  </form>
                  """.formatted(username);
        String progressNote = "";
        String actionLabel = "Άνοιξε την αποστολή";
        if (username != null) {
            try {
                var team = teams.forMember(username);
                if (team.isPresent()) {
                    Optional<Integer> findings = savedProgressFindings(team.orElseThrow().code());
                    if (findings.isPresent()) {
                        progressNote = "<p class=\"mission-players\">Αποθηκευμένη πρόοδος: "
                                + findings.orElseThrow() + " από 3 ευρήματα</p>";
                        actionLabel = "Συνέχεια βάρδιας";
                    }
                }
            } catch (IOException ignored) {
                // Keep catalog accessible even if progress storage is temporarily unavailable.
            }
        }
        renderPage(exchange, "catalog.html", 200, Map.of(
                "{{account-nav}}", navigation,
                "{{lighthouse-title}}", escapeHtml(lighthouse.title()),
                "{{alps-title}}", escapeHtml(alps.title()),
                "{{mission-progress}}", progressNote,
                "{{mission-action}}", actionLabel));
    }

    private synchronized void builderApi(HttpExchange exchange, String method) throws IOException {
        String username = signedInUsername(exchange);
        if (username == null) {
            respond(exchange, 401, "application/json", "{}");
            return;
        }
        try {
            if (method.equals("GET")) {
                var team = teams.forMember(username);
                respond(exchange, 200, "application/json", TERMINAL_JSON.toJson(Map.of(
                        "missions", customMissions.owned(username), "templates", builderTemplates,
                        "team", team.map(TeamRegistry.Team::name).orElse(""))));
                return;
            }
            if (!method.equals("POST")) {
                methodNotAllowed(exchange, "GET, POST");
                return;
            }
            var form = readForm(exchange, 65536);
            if (form == null) {
                return;
            }
            String action = form.getOrDefault("action", "");
            String code = form.getOrDefault("code", "");
            if (action.equals("preview") && (form.keySet().equals(Set.of("action", "puzzle"))
                    || form.keySet().equals(Set.of("action", "puzzle", "answer")))) {
                CustomMission.Puzzle puzzle;
                try {
                    puzzle = TERMINAL_JSON.fromJson(form.get("puzzle"), CustomMission.Puzzle.class);
                    if (puzzle == null) {
                        throw new IllegalArgumentException("Puzzle required");
                    }
                } catch (RuntimeException invalid) {
                    respond(exchange, 422, "application/json", "{}");
                    return;
                }
                boolean correct = form.containsKey("answer") && puzzle.accepts(form.get("answer"));
                respond(exchange, 200, "application/json", TERMINAL_JSON.toJson(Map.of(
                        "puzzle", puzzle.visible(correct, "all", "", ""), "correct", correct)));
                return;
            }
            if (action.equals("create") || action.equals("save")) {
                if (!form.keySet().equals(action.equals("create") ? Set.of("action", "definition")
                        : Set.of("action", "definition", "code"))) {
                    respond(exchange, 400, "application/json", "{}");
                    return;
                }
                CustomMission definition;
                try {
                    definition = TERMINAL_JSON.fromJson(form.get("definition"), CustomMission.class);
                    if (definition == null) {
                        throw new IllegalArgumentException("Mission required");
                    }
                } catch (RuntimeException invalid) {
                    respond(exchange, 422, "application/json", "{}");
                    return;
                }
                if (action.equals("create")) {
                    code = customMissions.create(username, definition);
                } else if (!customMissions.update(username, code, definition, false)) {
                    respond(exchange, 409, "application/json", "{}");
                    return;
                }
            } else if (form.keySet().equals(Set.of("action", "code")) && action.equals("publish")) {
                if (!customMissions.update(username, code, null, true)) {
                    respond(exchange, 409, "application/json", "{}");
                    return;
                }
            } else if (form.keySet().equals(Set.of("action", "code")) && action.equals("delete")) {
                if (!customMissions.delete(username, code)) {
                    respond(exchange, 404, "application/json", "{}");
                    return;
                }
            } else {
                respond(exchange, 400, "application/json", "{}");
                return;
            }
            if (!action.equals("create")) {
                discardTemplateProgress(code);
            }
            respond(exchange, 200, "application/json", TERMINAL_JSON.toJson(Map.of("code", code)));
        } catch (IOException storageFailure) {
            respond(exchange, 503, "application/json", "{}");
        }
    }

    private void discardTemplateProgress(String code) {
        String prefix = code + ":";
        rooms.keySet().removeIf(key -> key.startsWith(prefix));
        seatsByUsername.keySet().removeIf(key -> key.startsWith(prefix));
        alpsTeams.keySet().removeIf(key -> key.startsWith(prefix));
        alpsSolo.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private synchronized void customMissionApi(HttpExchange exchange, String method) throws IOException {
        if (!method.equals("POST")) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        String username = signedInUsername(exchange);
        if (username == null) {
            respond(exchange, 401, "application/json", "{}");
            return;
        }
        var form = readForm(exchange, 2048);
        if (form == null) {
            return;
        }
        String code = form.getOrDefault("code", "").strip().toUpperCase(Locale.ROOT);
        String action = form.getOrDefault("action", "");
        String mode = form.getOrDefault("mode", "");
        boolean submit = action.equals("submit");
        if (!code.matches("[0-9A-F]{12}") || !Set.of("solo", "team").contains(mode)
                || !Set.of("start", "poll", "submit").contains(action)
                || !form.keySet().equals(submit ? Set.of("action", "code", "mode", "puzzle", "answer")
                : Set.of("action", "code", "mode"))
                || (submit && !form.get("puzzle").matches("[0-3]"))) {
            respond(exchange, 400, "application/json", "{}");
            return;
        }
        try {
            var saved = customMissions.find(code);
            if (saved != null && (saved.definition().lighthouse() != null || saved.definition().alps() != null)) {
                if (!action.equals("start") || !canPlayTemplate(saved, username)) {
                    respond(exchange, 404, "application/json", "{}");
                    return;
                }
                String path = saved.definition().lighthouse() != null ? "/play" : "/alps";
                respond(exchange, 200, "application/json", TERMINAL_JSON.toJson(Map.of("url", path + "?mission=" + code)));
                return;
            }
            String teamCode = null;
            List<String> members = List.of(username);
            boolean canStart = true;
            if (mode.equals("team")) {
                var team = teams.forMember(username);
                if (team.isEmpty()) {
                    respond(exchange, 403, "application/json", "{}");
                    return;
                }
                teamCode = team.orElseThrow().code();
                members = teams.members(teamCode);
                if (members.size() < 2 || members.size() > 4) {
                    respond(exchange, 403, "application/json", "{}");
                    return;
                }
                canStart = team.orElseThrow().creator().equals(username);
            }
            var result = customMissions.play(username, code, teamCode, members, canStart, action,
                    submit ? Integer.parseInt(form.get("puzzle")) : -1, form.getOrDefault("answer", ""));
            respond(exchange, result.status(), "application/json", TERMINAL_JSON.toJson(result.state()));
        } catch (IOException storageFailure) {
            respond(exchange, 503, "application/json", "{}");
        }
    }

    private void alpsPage(HttpExchange exchange, String method, GameScope scope) throws IOException {
        String username = signedInUsername(exchange);
        if (username == null) {
            redirect(exchange, "/login");
            return;
        }
        if (method.equals("GET")) {
            handleAlpsLobby(exchange, username, Map.of(), scope);
        } else if (method.equals("POST")) {
            var form = readForm(exchange);
            if (form != null) {
                handleAlpsLobby(exchange, username, form, scope);
            }
        } else {
            methodNotAllowed(exchange, "GET, POST");
        }
    }

    private AlpsInvestigation loadAlpsCheckpoint(String owner, boolean solo, GameScope scope) throws IOException {
        var investigation = new AlpsInvestigation(scope.alpsSettings());
        var saved = scope.store().findAlps(owner, solo);
        if (saved.isPresent()) {
            var checkpoint = TERMINAL_JSON.fromJson(saved.orElseThrow(), AlpsInvestigation.Checkpoint.class);
            investigation.restore(checkpoint, alps);
        }
        return investigation;
    }

    private void startAlps(String owner, boolean solo, AlpsInvestigation investigation, GameScope scope) throws IOException {
        var before = investigation.checkpoint();
        investigation.start(System.currentTimeMillis());
        persistAlps(owner, solo, investigation, before, scope);
    }

    private void persistAlps(String owner, boolean solo, AlpsInvestigation investigation,
                             AlpsInvestigation.Checkpoint before, GameScope scope) throws IOException {
        var checkpoint = investigation.checkpoint();
        if (!checkpoint.equals(before)) {
            try {
                scope.store().saveAlps(owner, solo, TERMINAL_JSON.toJson(checkpoint));
            } catch (IOException storageFailure) {
                investigation.restore(before, alps);
                throw storageFailure;
            }
        }
    }

    private boolean saveAlpsProgress(HttpExchange exchange, String owner, boolean solo, AlpsInvestigation investigation,
                                    AlpsInvestigation.Checkpoint before, GameScope scope) throws IOException {
        try {
            persistAlps(owner, solo, investigation, before, scope);
            return true;
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Alps progress unavailable");
            return false;
        }
    }

    private synchronized void handleAlpsLobby(HttpExchange exchange, String username, Map<String, String> form, GameScope scope)
            throws IOException {
        boolean viewing = "GET".equals(exchange.getRequestMethod());
        if (viewing && soloGame(exchange) && alpsSolo.containsKey(scope.key(username))) {
            showAlpsTrain(exchange, List.of(Role.values()), scope);
            return;
        }
        if (form.equals(Map.of("mode", "solo")) && alps.acceptsPlayerCount(1)) {
            if (!alpsSolo.containsKey(scope.key(username))) {
                try {
                    var investigation = loadAlpsCheckpoint(username, true, scope);
                    startAlps(username, true, investigation, scope);
                    alpsSolo.put(scope.key(username), investigation);
                } catch (IOException storageFailure) {
                    respond(exchange, 503, "text/plain", "Alps progress unavailable");
                    return;
                }
            }
            redirect(exchange, scope.url("/alps?solo"));
            return;
        }
        Optional<TeamRegistry.Team> membership;
        try {
            membership = teams.forMember(username);
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Teams unavailable");
            return;
        }
        if (viewing) {
            var lobby = membership.map(team -> alpsTeams.get(scope.key(team.code())));
            var roles = lobby.map(teamLobby -> teamLobby.rolesFor(username)).orElse(List.of());
            if (!roles.isEmpty()) {
                showAlpsTrain(exchange, roles, scope);
                return;
            }
            showAlpsLobby(exchange, 200, alpsTeamPanel(membership, username, scope), "", scope);
            return;
        }
        boolean start = form.equals(Map.of("mode", "team"));
        Role role = Arrays.stream(Role.values()).filter(value -> value.name().equals(form.get("role")))
                .findFirst().orElse(null);
        if (!start && (form.size() != 1 || role == null)) {
            showAlpsLobby(exchange, 400, alpsTeamPanel(membership, username, scope), "Άγνωστη επιλογή.", scope);
            return;
        }
        if (membership.isEmpty()) {
            showAlpsLobby(exchange, 403, alpsTeamPanel(membership, username, scope),
                    "Για ομαδική έρευνα χρειάζεται συμμετοχή σε ομάδα.", scope);
            return;
        }
        var team = membership.orElseThrow();
        if (start && !team.creator().equals(username)) {
            showAlpsLobby(exchange, 403, teamLobbyPanel(team, username, scope),
                    "Μόνο ο δημιουργός της ομάδας μπορεί να ξεκινήσει.", scope);
            return;
        }
        AlpsLobby lobby = alpsTeams.get(scope.key(team.code()));
        if (!start && lobby == null) {
            try {
                lobby = new AlpsLobby(loadAlpsCheckpoint(team.code(), false, scope));
                alpsTeams.put(scope.key(team.code()), lobby);
            } catch (IOException storageFailure) {
                respond(exchange, 503, "text/plain", "Alps progress unavailable");
                return;
            }
        }
        if (start && lobby != null && lobby.canStart(username, alps)) {
            try {
                startAlps(team.code(), false, lobby.investigation(), scope);
            } catch (IOException storageFailure) {
                respond(exchange, 503, "text/plain", "Alps progress unavailable");
                return;
            }
        }
        boolean accepted = start ? lobby != null && lobby.start(username, alps) : lobby.select(username, role, alps);
        if (!accepted) {
            showAlpsLobby(exchange, 409, teamLobbyPanel(team, username, scope),
                    start ? "Δύο παίκτες πρέπει πρώτα να διαλέξουν ρόλο."
                            : "Ο ρόλος ή η θέση δεν είναι διαθέσιμα.", scope);
            return;
        }
        redirect(exchange, scope.url("/alps"));
    }

    private record TerminalRun(String player, String owner, boolean solo,
                               AlpsInvestigation investigation, Object runIdentity) { }

    private TerminalRun analystRun(HttpExchange exchange, GameScope scope) throws IOException {
        String username = signedInUsername(exchange);
        if (username == null) {
            return null;
        }
        if (soloGame(exchange)) {
            AlpsInvestigation investigation = alpsSolo.get(scope.key(username));
            return investigation == null ? null : new TerminalRun(username, username, true, investigation, investigation);
        }
        var team = teams.forMember(username);
        AlpsLobby lobby = team.map(member -> alpsTeams.get(scope.key(member.code()))).orElse(null);
        return lobby != null && lobby.rolesFor(username).contains(Role.ANALYST)
                ? new TerminalRun(username, team.orElseThrow().code(), false, lobby.investigation(), lobby.runIdentity()) : null;
    }

    private void alpsTerminal(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        var form = readForm(exchange);
        if (form == null) {
            return;
        }
        String action = form.getOrDefault("action", "");
        TerminalRun run;
        synchronized (this) {
            run = analystRun(exchange, scope);
            if (run == null) {
                respond(exchange, 403, "text/plain", "Analyst role required");
                return;
            }
            if (!run.investigation().canSearchSpiez()) {
                respond(exchange, 403, "application/json", "{}");
                return;
            }
            var investigation = run.investigation();
            boolean temperature = "temperature".equals(action) && form.keySet().equals(Set.of("action", "hour"));
            boolean transfer = "transfer".equals(action) && form.keySet().equals(Set.of("action", "hour", "record"));
            if (temperature || transfer) {
                var before = investigation.checkpoint();
                int status = temperature ? investigation.selectTemperature(form.get("hour"))
                        : investigation.acquireTransfer(form.get("hour"), form.get("record"), alps);
                if (saveAlpsProgress(exchange, run.owner(), run.solo(), investigation, before, scope)) {
                    respond(exchange, status, "application/json", "{}");
                }
                return;
            }
            if ("weather".equals(action) && (!form.equals(Map.of("action", "weather")) || !run.investigation().stationVerified())) {
                respond(exchange, 422, "application/json", "{}");
                return;
            }
        }

        Object result;
        boolean verifiedStation = false;
        Double arrivalTemperature = null;
        try {
            if ("search".equals(action) && form.keySet().equals(Set.of("action", "query"))
                    && form.get("query").strip().matches("[\\p{L}0-9 ,.'-]{2,45}")) {
                var stationName = alpsArchive.canonicalStation().name();
                String query = form.get("query").strip();
                if (stationName.toLowerCase(Locale.ROOT).equals(query.toLowerCase(Locale.ROOT))) {
                    var stations = alpsArchive.lookup(stationName);
                    verifiedStation = stations.values().stream().anyMatch(alpsArchive::canonical);
                    result = Map.of("source", stations.source(), "verified", verifiedStation,
                            "station", verifiedStation ? stationName : "");
                } else {
                    result = Map.of("verified", false, "station", "");
                }
            } else if ("weather".equals(action)) {
                var weatherResult = alpsArchive.weather(alpsArchive.canonicalStation());
                arrivalTemperature = weatherResult.values().get(AlpsArchiveClient.TRANSFER_HOUR);
                result = weatherResult;
            } else {
                respond(exchange, 400, "application/json", "{}");
                return;
            }
        } catch (IOException unavailable) {
            respond(exchange, 503, "application/json", "{}");
            return;
        }

        synchronized (this) {
            if (scope.copy() != null
                    && templateScope(exchange, "/api/alps/terminal", exchange.getRequestURI().getRawQuery()) == null) {
                return;
            }
            TerminalRun current = analystRun(exchange, scope);
            if (current == null || !current.player().equals(run.player())
                    || current.runIdentity() != run.runIdentity()) {
                respond(exchange, 409, "application/json", "{}");
                return;
            }
            var investigation = current.investigation();
            var before = investigation.checkpoint();
            if (verifiedStation) {
                investigation.verifyStation();
            }
            if (arrivalTemperature != null) {
                investigation.verifyWeather(arrivalTemperature);
            }
            if (!saveAlpsProgress(exchange, current.owner(), current.solo(), investigation, before, scope)) {
                return;
            }
        }
        respond(exchange, 200, "application/json", TERMINAL_JSON.toJson(result));
    }

    private synchronized void alpsInterrogation(HttpExchange exchange, String method, GameScope scope) throws IOException {
        boolean posting = method.equals("POST");
        if (!posting && !method.equals("GET")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        String username = signedInUsername(exchange);
        if (username == null) {
            respond(exchange, 401, "text/plain", "Sign in before playing");
            return;
        }
        AlpsInvestigation investigation;
        List<Role> roles;
        String owner = username;
        boolean solo = soloGame(exchange);
        if (solo) {
            investigation = alpsSolo.get(scope.key(username));
            roles = List.of(Role.values());
        } else {
            Optional<TeamRegistry.Team> membership;
            try {
                membership = teams.forMember(username);
            } catch (IOException storageFailure) {
                respond(exchange, 503, "text/plain", "Teams unavailable");
                return;
            }
            owner = membership.map(TeamRegistry.Team::code).orElse("");
            AlpsLobby lobby = membership.map(team -> alpsTeams.get(scope.key(team.code()))).orElse(null);
            investigation = lobby == null ? null : lobby.investigation();
            roles = lobby == null ? List.of() : lobby.rolesFor(username);
        }
        boolean canAsk = roles.contains(Role.INTERROGATOR);
        if (investigation == null || roles.isEmpty()) {
            respond(exchange, 403, "text/plain", "Interrogation unavailable");
            return;
        }
        AlpsPuzzles puzzles = investigation.puzzles(alps);
        boolean detective = roles.contains(Role.DETECTIVE);
        boolean archivist = roles.contains(Role.FORENSICS);
        AlpsInvestigation.Reply reply = null;
        int status = 200;
        if (posting) {
            var form = readForm(exchange);
            if (form == null) {
                return;
            }
            var before = investigation.checkpoint();
            if (form.containsKey("report")) {
                status = investigation.updateReport(form, System.currentTimeMillis());
            } else if (investigation.completed()) {
                status = 409;
            } else if (form.containsKey("board")) {
                var edit = investigation.editBoard(form);
                status = edit.status();
                investigation.acceptBoard(edit.board());
            } else if (form.containsKey("puzzle")) {
                status = applyAlpsPuzzle(form, investigation, puzzles, detective, archivist);
            } else if (!canAsk) {
                status = 403;
            } else if (form.keySet().equals(Set.of("question")) || form.keySet().equals(Set.of("question", "evidence"))) {
                var turn = investigation.act(form.get("question"), form.getOrDefault("evidence", ""));
                status = turn.status();
                reply = turn.reply();
            } else {
                status = 400;
            }
            if (!saveAlpsProgress(exchange, owner, solo, investigation, before, scope)) {
                return;
            }
        }
        boolean identityAvailable = detective && investigation.canIdentify();
        boolean luggageAvailable = archivist && investigation.canOpenLuggage();
        var physical = Map.of(
                "canIdentify", identityAvailable,
                "canOpenLuggage", luggageAvailable,
                "identitySolved", puzzles.solved(AlpsPuzzles.IDENTITY),
                "luggageSolved", puzzles.solved(AlpsPuzzles.LUGGAGE),
                "codeHint", luggageAvailable && puzzles.showCodeHint(),
                "bagTag", luggageAvailable ? scope.alpsSettings().bagTag() : "",
                "documents", identityAvailable ? puzzles.visibleDocuments() : List.of());
        var result = new LinkedHashMap<String, Object>();
        result.put("canAsk", canAsk);
        result.put("canResearch", roles.contains(Role.ANALYST) && investigation.canSearchSpiez());
        result.put("stationVerified", roles.contains(Role.ANALYST) && investigation.stationVerified());
        result.put("coldTemperatureFound", investigation.coldTemperatureFound());
        result.put("physical", physical);
        result.put("questions", canAsk ? investigation.questions() : List.of());
        result.put("findings", investigation.findings());
        result.put("people", investigation.people());
        if (investigation.boardAvailable()) {
            var board = investigation.checkpoint().board();
            result.put("board", Map.of("cards", board.cards(), "connections", board.connections(),
                    "notes", board.notes().stream().map(note -> new gr.escapehub.mission.EvidenceBoard.Note(
                            note.id(), scope.alpsSettings().text(note.label()), note.anchors())).toList(), "accusationUnlocked", board.readyForAccusation()));
            if (board.readyForAccusation()) {
                result.put("report", investigation.report());
                result.put("reportSummary", List.of(
                        "Ο William White ήταν ο Richard Red.",
                        "Εκδίκηση για τον θάνατο της Vera Violet.",
                        "Η απόδειξη παραλαβής γυαλιών στο Spiez διέψευσε το αρχικό άλλοθι.").stream()
                        .map(scope.alpsSettings()::text).toList());
            }
        }
        result.put("reply", reply);
        respond(exchange, status, "application/json", TERMINAL_JSON.toJson(result));
    }

    private static int applyAlpsPuzzle(Map<String, String> form, AlpsInvestigation investigation,
                                       AlpsPuzzles puzzles, boolean detective, boolean archivist) {
        return switch (form.get("puzzle")) {
            case "identity" -> {
                if (!detective || !investigation.canIdentify()) {
                    yield 403;
                }
                if (!form.keySet().equals(Set.of("puzzle", "record", "archive"))) {
                    yield 400;
                }
                int status = puzzles.compare(form.get("record"), form.get("archive"));
                if (status == 200) {
                    investigation.collectIdentity();
                }
                yield status;
            }
            case "luggage" -> {
                if (!archivist || !investigation.canOpenLuggage()) {
                    yield 403;
                }
                yield form.keySet().equals(Set.of("puzzle", "code")) ? puzzles.unlock(form.get("code")) : 400;
            }
            case "examine" -> {
                if (!form.keySet().equals(Set.of("puzzle", "record"))) {
                    yield 400;
                }
                String id = form.get("record");
                boolean permitted = switch (id) {
                    case AlpsInvestigation.WARRANT, AlpsInvestigation.LUGGAGE_SLIP -> detective;
                    case AlpsInvestigation.RESPONSIBILITY, AlpsInvestigation.OLD_STATEMENT -> archivist;
                    default -> false;
                };
                yield permitted ? investigation.examine(id) : 403;
            }
            default -> 400;
        };
    }

    private void showAlpsLobby(HttpExchange exchange, int status, String panel, String feedback, GameScope scope) throws IOException {
        renderPage(exchange, "alps.html", status, Map.of(
                "{{alps-title}}", escapeHtml(scope.copy() == null ? alps.title() : scope.copy().title()),
                "{{panel}}", panel.replace("href=\"/alps\"", "href=\"" + scope.url("/alps") + "\""),
                "{{feedback}}", feedback, "action=\"/alps\"", "action=\"" + scope.url("/alps") + "\""));
    }

    private String alpsTeamPanel(Optional<TeamRegistry.Team> membership, String username, GameScope scope) {
        return membership.isPresent() ? teamLobbyPanel(membership.orElseThrow(), username, scope) : """
                <p>Δημιούργησε ή μπες σε ομάδα για να παίξεις με συμπαίκτες.</p>
                <a class="secondary-button" href="/teams">Η ομάδα μου</a>
                """;
    }

    private String teamLobbyPanel(TeamRegistry.Team team, String username, GameScope scope) {
        AlpsLobby lobby = alpsTeams.get(scope.key(team.code()));
        String heading = "<h2>" + escapeHtml(team.name()) + "</h2>";
        if (lobby != null && lobby.started()) {
            return heading + (lobby.rolesFor(username).isEmpty()
                    ? "<p>Η έρευνα έχει ήδη ξεκινήσει με άλλα μέλη.</p>"
                    : "<a class=\"secondary-button\" href=\"/alps\">Συνέχεια στην έρευνα</a>");
        }
        Map<String, Role> choices = lobby == null ? Map.of() : lobby.choices();
        String buttons = Arrays.stream(Role.values()).map(role -> {
            String owner = choices.entrySet().stream().filter(entry -> entry.getValue() == role)
                    .map(Map.Entry::getKey).findFirst().orElse("");
            boolean owned = owner.equals(username);
            return """
                    <button class="alps-role" name="role" value="%s" aria-pressed="%s"%s>
                      <strong>%s</strong><small>%s</small><span>%s</span>
                    </button>
                    """.formatted(role.name(), owned, owner.isEmpty() || owned ? "" : " disabled",
                    roleName(role), roleDetail(role), owned ? "Ο ρόλος σου" : owner.isEmpty() ? "Διαθέσιμος" : owner);
        }).collect(Collectors.joining());
        String start = team.creator().equals(username)
                ? "<button class=\"return-button\" name=\"mode\" value=\"team\""
                        + (lobby != null && lobby.canStart(username, alps) ? "" : " disabled") + ">Έναρξη έρευνας</button>"
                : "<p>Ο δημιουργός της ομάδας ξεκινά την έρευνα.</p>";
        return heading + "<p>" + choices.size() + " από " + alps.maxPlayers() + " παίκτες έχουν επιλέξει ρόλο.</p>"
                + "<form method=\"post\" class=\"alps-roles\" aria-label=\"Επιλογή ρόλου\">" + buttons + "</form>"
                + "<form method=\"post\" class=\"alps-actions\">" + start
                + "<a class=\"secondary-button\" href=\"/alps\">Ανανέωση ρόλων</a></form>";
    }

    private void showAlpsTrain(HttpExchange exchange, List<Role> roles, GameScope scope) throws IOException {
        var substitutions = new LinkedHashMap<String, String>();
        substitutions.put("{{alps-title}}", escapeHtml(scope.copy() == null ? alps.title() : scope.copy().title()));
        substitutions.put("{{roles}}", roles.stream().map(DemoServer::roleName).collect(Collectors.joining(" · ")));
        if (scope.copy() != null) {
            for (String phrase : List.of("ο William White, βρέθηκε", "ο White πήγε", "του White με τις τρεις εγγραφές",
                    "παλιά κατάθεση Vincent", "άλλοθι του Vincent όταν", "Ο Simon βρήκε")) {
                substitutions.put(phrase, escapeHtml(scope.alpsSettings().text(phrase)));
            }
        }
        renderPage(exchange, "alps-train.html", 200, substitutions);
    }

    private static String roleName(Role role) {
        return switch (role) {
            case DETECTIVE -> "Ντετέκτιβ";
            case INTERROGATOR -> "Ανακριτής";
            case ANALYST -> "Αναλυτής";
            case FORENSICS -> "Αρχειοθέτης";
        };
    }

    private static String roleDetail(Role role) {
        return switch (role) {
            case DETECTIVE -> "Έγγραφα και ταυτότητα";
            case INTERROGATOR -> "Ύποπτοι και καταθέσεις";
            case ANALYST -> "Σταθμός, καιρός και αρχεία";
            case FORENSICS -> "Βαλίτσα και παλιά έγγραφα";
        };
    }

    private synchronized Optional<Integer> savedProgressFindings(String teamCode) throws IOException {
        return savedProgressFindings(teamCode, originalGame);
    }

    private synchronized Optional<Integer> savedProgressFindings(String teamCode, GameScope scope) throws IOException {
        Room active = rooms.get(scope.key(teamCode));
        if (active != null) {
            return active.hasUnfinishedProgress() ? Optional.of(active.findingsCount()) : Optional.empty();
        }
        return scope.store().find(teamCode)
                .filter(ShiftStore.SavedShift::hasProgress)
                .map(ShiftStore.SavedShift::findingsCount);
    }

    private synchronized void teamsPage(HttpExchange exchange, String method) throws IOException {
        String username = signedInUsername(exchange);
        if (username == null) {
            redirect(exchange, "/login");
            return;
        }
        try {
            if (method.equals("GET")) {
                showTeams(exchange, username, 200, "", "");
            } else if (method.equals("POST")) {
                var form = readForm(exchange);
                if (form == null) {
                    return;
                }
                var membership = teams.forMember(username);
                if (form.equals(Map.of("leave", "yes"))) {
                    if (membership.isPresent()) {
                        var team = membership.orElseThrow();
                        if (teams.memberCount(team.code()) <= 1
                                && savedProgressFindings(team.code()).isPresent()) {
                            showTeams(exchange, username, 200, "", "leave");
                            return;
                        }
                        leaveTeam(team, username);
                    }
                } else if (form.equals(Map.of("leave", "confirm"))) {
                    if (membership.isPresent()) {
                        leaveTeam(membership.orElseThrow(), username);
                    }
                } else if (form.equals(Map.of("delete", "yes"))) {
                    if (membership.isPresent()) {
                        var team = membership.orElseThrow();
                        if (!team.creator().equals(username)) {
                            showTeams(exchange, username, 403, "Μόνο ο δημιουργός μπορεί να διαγράψει την ομάδα.", "");
                            return;
                        }
                        if (savedProgressFindings(team.code()).isPresent()) {
                            showTeams(exchange, username, 200, "", "delete");
                            return;
                        }
                        deleteTeamAndRoom(team.code());
                    }
                } else if (form.equals(Map.of("delete", "confirm"))) {
                    if (membership.isPresent()) {
                        var team = membership.orElseThrow();
                        if (!team.creator().equals(username)) {
                            showTeams(exchange, username, 403, "Μόνο ο δημιουργός μπορεί να διαγράψει την ομάδα.", "");
                            return;
                        }
                        deleteTeamAndRoom(team.code());
                    }
                } else if (membership.isPresent()) {
                    if (!Set.of("code").equals(form.keySet())
                            || !membership.orElseThrow().code().equalsIgnoreCase(form.get("code").strip())) {
                        showTeams(exchange, username, 409, "Αποχώρησε από την ομάδα σου για να αλλάξεις ομάδα.", "");
                        return;
                    }
                } else if (form.keySet().equals(Set.of("code"))) {
                    String code = form.get("code").strip().toUpperCase(Locale.ROOT);
                    if (!code.matches("[0-9A-F]{12}")) {
                        showTeams(exchange, username, 400, "Γράψε τον κωδικό πρόσκλησης των 12 χαρακτήρων.", "");
                        return;
                    }
                    if (!teams.join(code, username)) {
                        showTeams(exchange, username, 404, "Δεν βρέθηκε ομάδα με αυτόν τον κωδικό.", "");
                        return;
                    }
                } else {
                    String name = form.getOrDefault("name", "").strip();
                    if (!form.keySet().equals(Set.of("name")) || name.isEmpty() || name.length() > 40
                            || name.codePoints().anyMatch(Character::isISOControl)) {
                        showTeams(exchange, username, 400, "Γράψε όνομα ομάδας έως 40 χαρακτήρες.", "");
                        return;
                    }
                    teams.create(name, username);
                }
                redirect(exchange, "/teams");
            } else {
                methodNotAllowed(exchange, "GET, POST");
            }
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Teams unavailable");
        }
    }

    private void leaveTeam(TeamRegistry.Team team, String username) throws IOException {
        boolean lastMember = teams.memberCount(team.code()) <= 1;
        teams.leave(team, username);
        alpsTeams.entrySet().removeIf(entry -> belongsToTeam(entry.getKey(), team.code())
                && entry.getValue().remove(username));
        if (lastMember) {
            rooms.keySet().stream().filter(key -> belongsToTeam(key, team.code())).toList().forEach(this::evictRoom);
        } else {
            rooms.forEach((key, room) -> {
                if (belongsToTeam(key, team.code())) {
                    room.removePlayer(username);
                }
            });
            seatsByUsername.keySet().removeIf(key -> key.equals(username) || key.endsWith(":" + username));
        }
    }

    private void deleteTeamAndRoom(String teamCode) throws IOException {
        teams.deleteTeam(teamCode);
        alpsTeams.keySet().removeIf(key -> belongsToTeam(key, teamCode));
        rooms.keySet().stream().filter(key -> belongsToTeam(key, teamCode)).toList().forEach(this::evictRoom);
    }

    private static boolean belongsToTeam(String key, String teamCode) {
        return key.equals(teamCode) || key.endsWith(":" + teamCode);
    }

    private void evictRoom(String teamCode) {
        Room room = rooms.remove(teamCode);
        if (room != null) {
            seatsByUsername.values().removeIf(other -> other.room() == room);
        }
    }

    private void showTeams(HttpExchange exchange, String username, int status, String feedback, String confirmAction)
            throws IOException {
        var membership = teams.forMember(username);
        boolean isCreator = membership.map(team -> team.creator().equals(username)).orElse(false);
        String list = membership
                .map(team -> "<p><strong>" + escapeHtml(team.name()) + "</strong> · "
                        + (team.creator().equals(username) ? "Δημιουργός · Κωδικός: <code>" + team.code() + "</code>"
                        : "Μέλος · Δημιουργός: " + team.creator()) + "</p>")
                .orElse("<p>Δεν ανήκεις ακόμη σε ομάδα.</p>");
        String warning = "";
        if (!confirmAction.isEmpty() && membership.isPresent()) {
            int findings = savedProgressFindings(membership.orElseThrow().code()).orElse(0);
            String actionName = escapeHtml(confirmAction);
            warning = """
                    <div class="team-warning" role="alert">
                      <p>Η ομάδα έχει αποθηκευμένη πρόοδο (%d από 3 ευρήματα). Αν διαγραφεί η ομάδα, η πρόοδος θα χαθεί οριστικά.</p>
                      <form method="post" action="/teams">
                        <button class="return-button" name="%s" value="confirm">Επιβεβαίωση διαγραφής</button>
                        <a class="text-button" href="/teams">Ακύρωση</a>
                      </form>
                    </div>
                    """.formatted(findings, actionName);
        }
        renderPage(exchange, "teams.html", status, Map.of(
                "{{teams}}", list,
                "{{feedback}}", feedback,
                "{{warning}}", warning,
                "{{show-team}}", membership.isEmpty() || !confirmAction.isEmpty() ? "hidden" : "",
                "{{show-delete}}", isCreator && confirmAction.isEmpty() ? "" : "hidden",
                "{{show-forms}}", membership.isPresent() ? "hidden" : ""));
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void login(HttpExchange exchange, String method) throws IOException {
        if (method.equals("GET")) {
            boolean mission = returnsToMission(exchange);
            if (signedInUsername(exchange) != null) {
                redirect(exchange, mission ? "/play" : "/");
            } else {
                loginPage(exchange, 200, mission, "");
            }
            return;
        }
        if (!method.equals("POST")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }

        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        boolean mission = "play".equals(form.get("next"));
        if (!form.keySet().equals(Set.of("username", "password", "next"))) {
            loginPage(exchange, 400, mission, "Συμπλήρωσε το όνομα χρήστη και τον κωδικό πρόσβασης.");
            return;
        }
        if (!allowLoginAttempt(exchange.getRemoteAddress().getAddress())) {
            exchange.getResponseHeaders().set("Retry-After", "60");
            loginPage(exchange, 429, mission, "Περίμενε ένα λεπτό και δοκίμασε ξανά.");
            return;
        }

        Optional<Account> account;
        try {
            account = accounts.authenticate(form.get("username"), form.get("password"));
        } catch (IOException storageFailure) {
            loginPage(exchange, 503, mission, "Η σύνδεση δεν είναι διαθέσιμη αυτή τη στιγμή. Δοκίμασε ξανά.");
            return;
        }
        if (account.isEmpty()) {
            loginPage(exchange, 401, mission, "Το όνομα χρήστη ή ο κωδικός πρόσβασης είναι λανθασμένα.");
            return;
        }
        signIn(exchange, account.orElseThrow().username());
        redirect(exchange, mission ? "/play" : "/");
    }

    private void logout(HttpExchange exchange, String method) throws IOException {
        if (!method.equals("POST")) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        if (!form.equals(Map.of("confirm", "yes"))) {
            respond(exchange, 400, "text/plain", "Invalid logout request");
            return;
        }
        synchronized (this) {
            loginSessions.remove(cookieId(exchange));
        }
        setLoginCookie(exchange, "", 0);
        redirect(exchange, "/");
    }

    private synchronized boolean allowLoginAttempt(InetAddress peer) {
        Instant now = Instant.now();
        loginWindows.values().removeIf(window -> !window.expiresAt().isAfter(now));
        LoginWindow window = loginWindows.getOrDefault(peer, new LoginWindow(now.plusSeconds(60), 0));
        if (window.attempts() >= LOGIN_ATTEMPTS_PER_MINUTE) {
            return false;
        }
        loginWindows.put(peer, new LoginWindow(window.expiresAt(), window.attempts() + 1));
        return true;
    }

    private void signIn(HttpExchange exchange, String username) {
        String id = startLoginSession(cookieId(exchange), username);
        setLoginCookie(exchange, id, LOGIN_LIFETIME.toSeconds());
    }

    private synchronized String startLoginSession(String oldId, String username) {
        Instant now = Instant.now();
        loginSessions.remove(oldId);
        loginSessions.values().removeIf(session -> username.equals(session.username())
                || !session.expiresAt().isAfter(now));
        String id = UUID.randomUUID().toString();
        loginSessions.put(id, new LoginSession(username, now.plus(LOGIN_LIFETIME)));
        return id;
    }

    private synchronized String signedInUsername(HttpExchange exchange) {
        String id = cookieId(exchange);
        LoginSession session = loginSessions.get(id);
        if (session == null) {
            return null;
        }
        if (!session.expiresAt().isAfter(Instant.now())) {
            loginSessions.remove(id);
            return null;
        }
        return session.username();
    }

    private static void setLoginCookie(HttpExchange exchange, String id, long maxAge) {
        exchange.getResponseHeaders().set("Set-Cookie",
                LOGIN_COOKIE + "=" + id + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=" + maxAge);
    }

    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(303, -1);
    }

    private static boolean returnsToMission(HttpExchange exchange) {
        return "next=play".equals(exchange.getRequestURI().getRawQuery());
    }

    private static void loginPage(HttpExchange exchange, int status, boolean mission, String feedback)
            throws IOException {
        renderPage(exchange, "login.html", status, Map.of(
                "{{destination}}", mission ? "play" : "",
                "{{feedback}}", feedback,
                "{{register-url}}", mission ? "/register?next=play" : "/register",
                "{{intro}}", mission ? "Συνδέσου για να ανοίξεις την αποστολή." : ""));
    }

    private static void renderPage(HttpExchange exchange, String name, int status, Map<String, String> replacements)
            throws IOException {
        try (var resource = DemoServer.class.getResourceAsStream("/web/" + name)) {
            if (resource == null) {
                respond(exchange, 404, "text/plain", "Not found");
                return;
            }
            String html = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            for (var replacement : replacements.entrySet()) {
                html = html.replace(replacement.getKey(), replacement.getValue());
            }
            respond(exchange, status, "text/html", html);
        }
    }

    private void enterRoom(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!method.equals("GET") && !method.equals("POST")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        String username = signedInUsername(exchange);
        if (username == null) {
            respond(exchange, 401, "text/plain", "Sign in before playing");
            return;
        }
        if (method.equals("GET")) {
            String status;
            try {
                status = lobbyStatus(username, scope);
            } catch (IOException storageFailure) {
                respond(exchange, 503, "text/plain", "Shift storage unavailable");
                return;
            }
            respond(exchange, 200, "application/json", status);
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        String startMode = form.getOrDefault("start", "");
        if (form.size() != 1 || !Set.of("yes", "resume", "new").contains(startMode)) {
            respond(exchange, 400, "text/plain", "Invalid mission request");
            return;
        }

        Entry entry;
        try {
            entry = joinRoom(username, startMode, scope);
        } catch (IOException storageFailure) {
            respond(exchange, 503, "text/plain", "Teams unavailable");
            return;
        }
        if (entry.room() == null) {
            respond(exchange, entry.status(), "text/plain", entry.message());
            return;
        }
        respond(exchange, entry.status(), "application/json", entry.room().snapshot(entry.seat()));
    }

    private synchronized String lobbyStatus(String username, GameScope scope) throws IOException {
        var teamOpt = teams.forMember(username);
        if (teamOpt.isEmpty()) {
            return "{\"inTeam\":false,\"isHost\":false,\"roomActive\":false,\"hasSavedProgress\":false,\"savedFindings\":0}";
        }
        var team = teamOpt.orElseThrow();
        boolean isHost = team.creator().equals(username);
        boolean roomActive = rooms.containsKey(scope.key(team.code()));
        Optional<Integer> findings = roomActive ? Optional.empty() : savedProgressFindings(team.code(), scope);
        return String.format(Locale.ROOT,
                "{\"inTeam\":true,\"isHost\":%s,\"roomActive\":%s,\"hasSavedProgress\":%s,\"savedFindings\":%d}",
                isHost, roomActive, findings.isPresent(), findings.orElse(0));
    }

    private synchronized Entry joinRoom(String username, String startMode, GameScope scope) throws IOException {
        var teamOpt = teams.forMember(username);
        if (teamOpt.isEmpty()) {
            return new Entry(403, null, "Join a team before playing", -1);
        }
        RoomSeat existing = seatsByUsername.get(scope.key(username));
        if (existing != null) {
            return new Entry(200, existing.room(), null, existing.seat());
        }

        var team = teamOpt.orElseThrow();
        String teamCode = team.code();
        Room room = rooms.get(scope.key(teamCode));
        boolean created = room == null;
        if (created) {
            if (!team.creator().equals(username)) {
                return new Entry(403, null, "Only the team creator can start or resume the shift", -1);
            }
            if (rooms.size() >= MAX_ROOMS) {
                return new Entry(503, null, "Demo full; restart the server", -1);
            }
            Optional<ShiftStore.SavedShift> saved = scope.store().find(teamCode);
            boolean hasProgress = saved.map(ShiftStore.SavedShift::hasProgress).orElse(false);
            if (hasProgress) {
                if ("yes".equals(startMode)) {
                    return new Entry(409, null, "Saved progress exists; choose resume or new", -1);
                }
                if ("new".equals(startMode)) {
                    room = new Room(lighthouse, teamCode, newSignal(scope), weather, scope.store(), 0L, scope.lighthouseSettings());
                } else {
                    room = Room.fromSaved(lighthouse, saved.orElseThrow(), weather, scope.store(),
                            scope.lighthouseSettings(), teams.members(teamCode));
                }
            } else {
                if ("resume".equals(startMode)) {
                    return new Entry(409, null, "No saved progress to resume", -1);
                }
                room = new Room(lighthouse, teamCode, newSignal(scope), weather, scope.store(), 0L, scope.lighthouseSettings());
            }
        }
        int seat = room.addPlayer(username);
        if (seat < 0) {
            return new Entry(409, null, "Room full", -1);
        }
        if (created) {
            rooms.put(scope.key(teamCode), room);
        }
        seatsByUsername.put(scope.key(username), new RoomSeat(room, seat));
        return new Entry(created ? 201 : 200, room, null, seat);
    }

    private String newSignal(GameScope scope) {
        if (!scope.lighthouseSettings().signal().isEmpty()) {
            return scope.lighthouseSettings().signal();
        }
        return random.ints(0, 10).distinct().limit(3).mapToObj(Integer::toString).collect(Collectors.joining());
    }

    private synchronized RoomSeat roomSeat(HttpExchange exchange, GameScope scope) {
        String username = signedInUsername(exchange);
        return username == null ? null : seatsByUsername.get(scope.key(username));
    }

    private void engineRoom(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!method.equals("GET") && !method.equals("POST")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        RoomSeat player = roomSeat(exchange, scope);
        if (player == null) {
            respond(exchange, 401, "text/plain", "Join a room before playing");
            return;
        }
        Room room = player.room();
        if (method.equals("GET")) {
            respond(exchange, 200, "application/json", room.snapshot(player.seat()));
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        String action = form.getOrDefault("action", "");
        String revision = form.getOrDefault("revision", "");
        if (form.size() != 2 || !ENGINE_CONTROLS.contains(action) || !revision.matches("[0-9]{1,18}")) {
            respond(exchange, 400, "text/plain", "Invalid mechanism or revision");
            return;
        }
        ActionResult result = room.act(player.seat(), action, Long.parseLong(revision));
        respond(exchange, result.status(), "application/json", result.body());
    }

    private void radio(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!method.equals("GET") && !method.equals("POST")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        RoomSeat player = roomSeat(exchange, scope);
        if (player == null) {
            respond(exchange, 401, "text/plain", "Join a room before playing");
            return;
        }
        if (method.equals("GET")) {
            respond(exchange, 200, "application/json", player.room().radioSnapshot(player.seat()));
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        String signal = form.getOrDefault("signal", "").strip().toUpperCase(Locale.ROOT);
        if (form.size() != 1 || !signal.matches("[0-9]{3}")) {
            respond(exchange, 400, "text/plain", "Invalid radio signal");
            return;
        }
        ActionResult result = player.room().confirmSignal(player.seat(), signal);
        respond(exchange, result.status(), "application/json", result.body());
    }

    private void archive(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!method.equals("GET") && !method.equals("POST")) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        RoomSeat player = roomSeat(exchange, scope);
        if (player == null) {
            respond(exchange, 401, "text/plain", "Join a room before playing");
            return;
        }
        Room room = player.room();
        if (method.equals("GET")) {
            respond(exchange, 200, "application/json", room.archiveSnapshot(player.seat()));
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        String record = form.getOrDefault("record", "").strip().toUpperCase(Locale.ROOT);
        String setting = form.getOrDefault("setting", "").strip();
        if (form.size() != 1 || !(record.matches("Q[1-9][0-9]{0,15}") || setting.matches("[1-8]"))) {
            respond(exchange, 400, "text/plain", "Invalid archive entry");
            return;
        }
        ActionResult result = room.confirmArchive(player.seat(), record, setting);
        respond(exchange, result.status(), "application/json", result.body());
    }

    private void lantern(HttpExchange exchange, String method, GameScope scope) throws IOException {
        if (!method.equals("POST")) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        RoomSeat player = roomSeat(exchange, scope);
        if (player == null) {
            respond(exchange, 401, "text/plain", "Join a room before playing");
            return;
        }
        Map<String, String> form = readForm(exchange);
        if (form == null) {
            return;
        }
        if (!form.keySet().equals(Set.of("setting", "power", "message"))
                || form.values().stream().anyMatch(String::isBlank)) {
            respond(exchange, 400, "text/plain", "Three findings required");
            return;
        }
        ActionResult result = player.room().lightLantern(player.seat(), form);
        respond(exchange, result.status(), "application/json", result.body());
    }

    private Map<String, String> readForm(HttpExchange exchange) throws IOException {
        return readForm(exchange, MAX_FORM_BYTES);
    }

    private Map<String, String> readForm(HttpExchange exchange, int maxBytes) throws IOException {
        String host = exchange.getRequestHeaders().getFirst("Host");
        String origin = "http://" + host;
        String local = "http://localhost:" + server.getAddress().getPort();
        if ((!origin.equals(url()) && !origin.equals(local))
                || !origin.equals(exchange.getRequestHeaders().getFirst("Origin"))) {
            respond(exchange, 403, "text/plain", "Same-origin request required");
            return null;
        }
        if (!"application/x-www-form-urlencoded".equals(exchange.getRequestHeaders().getFirst("Content-Type"))) {
            respond(exchange, 415, "text/plain", "Form data required");
            return null;
        }
        byte[] body = exchange.getRequestBody().readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            respond(exchange, 413, "text/plain", "Form data too large");
            return null;
        }
        Map<String, String> form = new HashMap<>();
        try {
            for (String field : new String(body, StandardCharsets.UTF_8).split("&", -1)) {
                String[] pair = field.split("=", 2);
                if (pair.length != 2 || form.putIfAbsent(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        URLDecoder.decode(pair[1], StandardCharsets.UTF_8)) != null) {
                    respond(exchange, 400, "text/plain", "Invalid form data");
                    return null;
                }
            }
        } catch (IllegalArgumentException malformedEncoding) {
            respond(exchange, 400, "text/plain", "Invalid form encoding");
            return null;
        }
        return form;
    }

    private static String cookieId(HttpExchange exchange) {
        String cookie = exchange.getRequestHeaders().getFirst("Cookie");
        String id = cookie == null ? "" : Arrays.stream(cookie.split(";"))
                .map(String::trim).filter(value -> value.startsWith(LOGIN_COOKIE + "="))
                .map(value -> value.substring(LOGIN_COOKIE.length() + 1)).findFirst().orElse("");
        return id.length() >= 2 && id.startsWith("\"") && id.endsWith("\"") ? id.substring(1, id.length() - 1) : id;
    }

    private static void methodNotAllowed(HttpExchange exchange, String allowed) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowed);
        respond(exchange, 405, "text/plain", "Method not allowed");
    }

    private static void respond(HttpExchange exchange, int status, String type, String body) throws IOException {
        respond(exchange, status, type + "; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        synchronized (this) {
            for (Room room : rooms.values()) {
                try {
                    room.persist();
                } catch (IOException ignored) {
                    // Best-effort save of elapsed time on shutdown.
                }
            }
        }
        server.stop(0);
        executor.close();
    }

    private record Entry(int status, Room room, String message, int seat) { }

    private record RoomSeat(Room room, int seat) { }

    private record LoginSession(String username, Instant expiresAt) { }

    private record LoginWindow(Instant expiresAt, int attempts) { }

    private record ActionResult(int status, String body) { }

    private record Completion(Instant completedAt, long durationSeconds) { }

    private static final class Room {
        private final String teamCode;
        private final ShiftStore shifts;
        private final TemplateSettings.Lighthouse settings;
        private final MissionDefinition definition;
        private final String[] activePlayers;
        private final String[] reservedSeats;
        private MissionProgress progress;
        private SequentialPuzzle puzzle;
        private ArchivePuzzle archive;
        private final ArchiveWeather weather;
        private RadioPuzzle radio;
        private final String lanternSetting;
        private final long baseElapsedSeconds;
        private final long startedNanos = System.nanoTime();
        private long revision;
        private boolean archiveIdentified;
        private final Map<String, Instant> retryAfter = new HashMap<>();
        private final Map<String, Integer> failedAttempts = new HashMap<>();
        private final boolean[] lanternConfirmed = new boolean[2];
        private Completion completion;

        private Room(MissionDefinition definition, String teamCode, String signal, ArchiveWeather weather,
                ShiftStore shifts, long baseElapsedSeconds, TemplateSettings.Lighthouse settings) {
            this.definition = definition;
            activePlayers = new String[definition.maxPlayers()];
            reservedSeats = new String[definition.maxPlayers()];
            this.teamCode = teamCode;
            this.weather = weather;
            this.shifts = shifts;
            this.settings = settings;
            this.baseElapsedSeconds = baseElapsedSeconds;
            lanternSetting = weather.setting(settings.positions());
            initializePuzzles(signal);
        }

        private void initializePuzzles(String signal) {
            progress = new MissionProgress(definition.paths().stream().map(MissionDefinition.Path::id).toList());
            puzzle = new SequentialPuzzle(progress, "engine-room", settings.sequence(), "power:" + settings.power());
            archive = new ArchivePuzzle(progress, lanternSetting);
            radio = new RadioPuzzle(progress, signal);
        }

        static Room fromSaved(MissionDefinition definition, ShiftStore.SavedShift saved, ArchiveWeather weather,
                ShiftStore shifts, TemplateSettings.Lighthouse settings, List<String> members) {
            Room room = new Room(definition, saved.teamCode(), saved.signal(), weather, shifts, saved.elapsedSeconds(), settings);
            room.reservedSeats[0] = saved.seat0Username();
            room.reservedSeats[1] = saved.seat1Username();
            room.restoreProgress(saved);
            // Old template checkpoints may still contain reservations for former team members.
            for (String reserved : room.reservedSeats.clone()) {
                if (reserved != null && !members.contains(reserved)) {
                    room.removePlayer(reserved);
                }
            }
            return room;
        }

        private void restoreProgress(ShiftStore.SavedShift saved) {
            for (int step = 0; step < saved.engineSteps() && step < settings.sequence().size(); step++) {
                puzzle.act(settings.sequence().get(step));
            }
            revision = saved.revision();
            archiveIdentified = saved.archiveIdentified();
            if (saved.archiveSolved()) {
                archive.confirm(lanternSetting);
            }
            if (saved.radioSolved()) {
                radio.confirm(saved.signal());
            }
            lanternConfirmed[0] = saved.lanternConfirmed0();
            lanternConfirmed[1] = saved.lanternConfirmed1();
        }

        synchronized int addPlayer(String name) throws IOException {
            for (int i = 0; i < definition.maxPlayers(); i++) {
                if (name.equalsIgnoreCase(activePlayers[i])) {
                    return i;
                }
            }
            for (int i = 0; i < definition.maxPlayers(); i++) {
                if (activePlayers[i] == null && name.equalsIgnoreCase(reservedSeats[i])) {
                    activePlayers[i] = name;
                    return i;
                }
            }
            for (int i = 0; i < definition.maxPlayers(); i++) {
                if (activePlayers[i] == null && reservedSeats[i] == null) {
                    reservedSeats[i] = name;
                    try {
                        persist();
                    } catch (IOException storageFailure) {
                        reservedSeats[i] = null;
                        throw storageFailure;
                    }
                    activePlayers[i] = name;
                    return i;
                }
            }
            return -1;
        }

        synchronized void removePlayer(String name) {
            for (int i = 0; i < definition.maxPlayers(); i++) {
                if (name.equalsIgnoreCase(activePlayers[i])) {
                    activePlayers[i] = null;
                }
                if (name.equalsIgnoreCase(reservedSeats[i])) {
                    reservedSeats[i] = null;
                    lanternConfirmed[i] = false;
                }
            }
        }

        private List<String> presentPlayers() {
            List<String> present = new ArrayList<>(definition.maxPlayers());
            for (String player : activePlayers) {
                if (player != null) {
                    present.add(player);
                }
            }
            return present;
        }

        synchronized boolean hasUnfinishedProgress() {
            return completion == null && (puzzle.completedSteps() > 0 || archiveIdentified
                    || archive.solved() || radio.message() != null
                    || lanternConfirmed[0] || lanternConfirmed[1]);
        }

        synchronized int findingsCount() {
            return (progress.solvedPaths().contains("engine-room") ? 1 : 0)
                    + (archive.solved() ? 1 : 0)
                    + (radio.message() != null ? 1 : 0);
        }

        private long currentElapsedSeconds() {
            return baseElapsedSeconds + TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedNanos);
        }

        synchronized void persist() throws IOException {
            if (completion != null) {
                shifts.delete(teamCode);
                return;
            }
            shifts.save(savedState());
        }

        private ShiftStore.SavedShift savedState() {
            return new ShiftStore.SavedShift(
                    teamCode,
                    reservedSeats[0],
                    reservedSeats[1],
                    radio.signal(),
                    puzzle.completedSteps(),
                    revision,
                    archiveIdentified,
                    archive.solved(),
                    radio.message() != null,
                    lanternConfirmed[0],
                    lanternConfirmed[1],
                    currentElapsedSeconds());
        }

        private boolean persistProgress(ShiftStore.SavedShift before) {
            try {
                persist();
                return true;
            } catch (IOException storageFailure) {
                // Restore under the room lock before another player can observe the failed action.
                initializePuzzles(before.signal());
                restoreProgress(before);
                return false;
            }
        }

        synchronized ActionResult confirmSignal(int seat, String signal) {
            if (seat != 0 || !definition.acceptsPlayerCount(presentPlayers().size())) {
                return new ActionResult(409, radioSnapshot(seat));
            }
            if (waiting("radio")) {
                return new ActionResult(429, radioSnapshot(seat));
            }
            var before = savedState();
            boolean accepted = radio.message() != null || radio.confirm(signal);
            if (accepted && !persistProgress(before)) {
                return new ActionResult(503, radioSnapshot(seat));
            }
            return new ActionResult(accepted ? 200 : reject("radio"), radioSnapshot(seat));
        }

        synchronized ActionResult confirmArchive(int seat, String record, String setting) {
            if (!definition.acceptsPlayerCount(presentPlayers().size()) || (!record.isEmpty() && seat != 1)
                    || (!setting.isEmpty() && (seat != 0 || !archiveIdentified))) {
                return new ActionResult(409, snapshot(seat));
            }
            if (waiting("archive")) {
                return new ActionResult(429, snapshot(seat));
            }
            var before = savedState();
            boolean accepted;
            if (!record.isEmpty()) {
                archiveIdentified |= ArchiveWeather.RECORD_ID.equals(record);
                accepted = archiveIdentified;
            } else {
                accepted = archive.solved() || archive.confirm(setting);
            }
            if (accepted && !persistProgress(before)) {
                return new ActionResult(503, snapshot(seat));
            }
            return new ActionResult(accepted ? 200 : reject("archive"), snapshot(seat));
        }

        synchronized String archiveSnapshot(int seat) {
            String report = seat == 1 && archiveIdentified ? weather.hours().stream()
                    .map(hour -> "{\"hour\":" + hour.hour() + ",\"gust\":" + hour.gust()
                            + ",\"direction\":" + quote(hour.direction()) + "}")
                    .collect(Collectors.joining(",")) : "";
            String compass = seat == 0 ? ArchiveWeather.DIRECTIONS.stream().map(Room::quote)
                    .collect(Collectors.joining(",")) : "";
            String positions = seat == 0 ? settings.positions().stream().map(Object::toString)
                    .collect(Collectors.joining(",")) : "";
            return "{\"identified\":" + archiveIdentified + ",\"date\":" + quote(ArchiveWeather.DATE.toString())
                    + ",\"title\":" + quote(seat == 0 ? ArchiveWeather.RECORD_TITLE : null)
                    + ",\"window\":" + (seat == 0 ? quote(ArchiveWeather.START_HOUR + ":00–"
                            + ArchiveWeather.END_HOUR + ":00") : "null")
                    + ",\"directions\":[" + compass + "],\"positions\":[" + positions + "],\"report\":[" + report + "]}";
        }

        synchronized ActionResult lightLantern(int seat, Map<String, String> findings) {
            if (!definition.acceptsPlayerCount(presentPlayers().size())) {
                return new ActionResult(409, snapshot(seat));
            }
            if (lanternConfirmed[seat]) {
                return new ActionResult(200, snapshot(seat));
            }
            if (!progress.finalPuzzleAvailable()) {
                return new ActionResult(409, snapshot(seat));
            }
            if (waiting("lantern")) {
                return new ActionResult(429, snapshot(seat));
            }
            String setting = findings.get("setting").strip();
            String power = findings.get("power").strip().replaceFirst("(?i)\\h*v$", "");
            if (!lanternSetting.equals(setting) || !settings.power().equals(power)
                    || !radio.message().equalsIgnoreCase(findings.get("message").strip())) {
                return new ActionResult(reject("lantern"), snapshot(seat));
            }
            var before = savedState();
            lanternConfirmed[seat] = true;
            if (lanternConfirmed[0] && lanternConfirmed[1]) {
                long durationSeconds = currentElapsedSeconds();
                completion = new Completion(Instant.now(), durationSeconds);
            }
            if (!persistProgress(before)) {
                completion = null;
                return new ActionResult(503, snapshot(seat));
            }
            return new ActionResult(200, snapshot(seat));
        }

        synchronized String radioSnapshot(int seat) {
            String signal = seat == 0 ? RadioPuzzle.morse(radio.signal()) : null;
            String key = seat == 1 ? RadioPuzzle.MORSE_DIGITS.stream().map(Room::quote).collect(Collectors.joining(",")) : "";
            return "{\"signal\":" + quote(signal) + ",\"key\":[" + key + "]"
                    + ",\"ready\":" + definition.acceptsPlayerCount(presentPlayers().size())
                    + ",\"message\":" + quote(radio.message()) + "}";
        }

        synchronized ActionResult act(int seat, String action, long expectedRevision) {
            // A delayed click must not overwrite progress made by another request.
            if (seat != 0 || !definition.acceptsPlayerCount(presentPlayers().size()) || revision != expectedRevision) {
                return new ActionResult(409, snapshot(seat));
            }
            if (waiting("engine")) {
                return new ActionResult(429, snapshot(seat));
            }
            int previousSteps = puzzle.completedSteps();
            if (previousSteps == settings.sequence().size()) {
                return new ActionResult(200, snapshot(seat));
            }
            if (!settings.sequence().get(previousSteps).equals(action)) {
                return new ActionResult(reject("engine"), snapshot(seat));
            }
            var before = savedState();
            puzzle.act(action);
            revision++;
            return new ActionResult(persistProgress(before) ? 200 : 503, snapshot(seat));
        }

        private boolean waiting(String puzzleName) {
            Instant retry = retryAfter.get(puzzleName);
            return retry != null && Instant.now().isBefore(retry);
        }

        private int reject(String puzzleName) {
            int failures = failedAttempts.merge(puzzleName, 1, (current, added) -> Math.min(4, current + added));
            retryAfter.put(puzzleName, Instant.now().plusSeconds(Math.min(12, 3L * failures)));
            return 422;
        }

        synchronized String snapshot(int seat) {
            boolean solved = progress.solvedPaths().contains("engine-room");
            String names = presentPlayers().stream().map(Room::quote).collect(Collectors.joining(","));
            String completed = completion == null ? "null" : String.format(Locale.ROOT,
                    "{\"completedAt\":%s,\"durationSeconds\":%d}",
                    quote(completion.completedAt().toString()), completion.durationSeconds());
            return String.format(Locale.ROOT,
                    "{\"players\":[%s],\"seat\":%d,\"revision\":%d,\"steps\":%d,\"solved\":%s,"
                            + "\"power\":%s,\"message\":%s,\"setting\":%s,"
                            + "\"lanternReady\":%s,\"lanternLit\":%s,\"lanternConfirmed\":%s,"
                            + "\"partnerLanternConfirmed\":%s,\"completion\":%s,\"manual\":%s}",
                    names, seat, revision, puzzle.completedSteps(), solved, solved ? settings.power() : "null",
                    quote(radio.message()), quote(archive.solved() ? lanternSetting : null),
                    progress.finalPuzzleAvailable(), completion != null, lanternConfirmed[seat],
                    lanternConfirmed[1 - seat], completed, quote(seat == 1
                            ? settings.manual() : null));
        }

        private static String quote(String text) {
            return text == null ? "null" : "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
                    .replace("\b", "\\b").replace("\f", "\\f") + "\"";
        }
    }
}
