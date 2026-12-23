package htre.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Edit;
import htre.model.EditType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Modifiers;
import htre.model.Quarter;
import htre.release.BoundaryClaims;
import htre.release.CmsChangeLists;
import htre.release.MueChange;
import htre.release.PtpChange;
import htre.release.QuarterDiff;
import htre.release.ReleaseJson;
import htre.release.Replay;
import htre.rules.CompiledRule;
import htre.rules.ImpactSimulator;
import htre.rules.Rule;
import htre.rules.RuleAnalyzer;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import htre.rules.RuleStore;
import htre.rules.draft.RuleDrafter;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import io.javalin.Javalin;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.http.HandlerType;
import io.javalin.http.staticfiles.Location;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/** The web page and the API behind it. It listens only on this computer. */
public final class Server implements AutoCloseable {

    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1");
    private static final int MAX_CHANGES = 100;
    /** Claims to look at for examples of each result. */
    private static final int EXAMPLE_CLAIMS = 50_000;
    private static final Path CMS_LISTS = Path.of("data", "raw", "changes");

    private final Workspace work;
    private final Javalin app;

    /** @param ui folder with the page */
    Server(Workspace work, Path ui) {
        this.work = work;
        this.app = Javalin.create(config -> {
            config.jetty.host = "127.0.0.1";
            config.startup.showJavalinBanner = false;
            config.staticFiles.add(files -> {
                files.directory = ui.toAbsolutePath().normalize().toString();
                files.location = Location.EXTERNAL;
                files.headers = Map.of("Cache-Control", "no-cache", "Content-Security-Policy", "default-src 'self'",
                        "X-Content-Type-Options", "nosniff");
            });
            config.routes.before("/api/*", Server::refuseOtherSites);
            addRoutes(config.routes);
            addErrors(config.routes);
        });
    }

    /** @param port 0 for any free port */
    void start(int port) {
        app.start(port);
    }

    /** Whether it shows made-up data. */
    public boolean demo() {
        return work.folders.demo();
    }

    public int port() {
        return app.port();
    }

    @Override
    public void close() {
        app.stop();
        work.close();
    }

    /** Another website open in the same browser must not be able to read claims or change rules. */
    private static void refuseOtherSites(Context ctx) {
        String host = ctx.host() == null ? "" : ctx.host().replaceFirst(":\\d+$", "");
        String origin = ctx.header("Origin");
        if (!LOCAL_NAMES.contains(host) || (origin != null && !LOCAL_NAMES.contains(hostOf(origin)))) {
            throw new ApiException("this page only answers on this computer");
        }
        if (ctx.method() == HandlerType.POST && !"application/json".equals(ctx.contentType())) {
            throw new ApiException("send JSON");
        }
    }

    private static String hostOf(String origin) {
        try {
            return String.valueOf(URI.create(origin).getHost());
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private void addRoutes(RoutesConfig routes) {
        routes.get("/api/status", ctx -> send(ctx, status()));
        routes.post("/api/stream/start", ctx -> {
            JsonNode body = body(ctx);
            work.startStream(text(body, "file"), body.path("rate").asInt());
            send(ctx, status());
        });
        routes.post("/api/stream/stop", ctx -> {
            work.stopStream();
            send(ctx, status());
        });
        routes.post("/api/tables/load", ctx -> {
            work.load(quarter(text(body(ctx), "quarter")));
            send(ctx, status());
        });
        routes.post("/api/tables/reset", ctx -> {
            work.resetTables();
            send(ctx, status());
        });

        routes.get("/api/claims", ctx -> send(ctx, findClaim(ctx.queryParam("file"), ctx.queryParam("id"))));
        routes.get("/api/claims/examples", ctx -> send(ctx, examples(ctx.queryParam("file"))));
        routes.post("/api/claims/check", ctx -> {
            Claim claim = typedClaim(body(ctx));
            send(ctx, Json.results(claim, work.tracing.process(claim, work.registry.get())));
        });

        routes.get("/api/rules", ctx -> send(ctx, Json.array(work.rules.all().stream().map(Json::history).toList())));
        routes.post("/api/rules/draft", ctx -> send(ctx, draft(body(ctx))));
        routes.post("/api/rules/check", ctx -> send(ctx, check(RuleJson.parse(body(ctx).path("rule")))));
        routes.post("/api/rules/simulate", ctx -> send(ctx, simulate(body(ctx))));
        routes.post("/api/rules", ctx -> {
            JsonNode body = body(ctx);
            RuleStore.Version saved = work.rules.save(RuleJson.parse(body.path("rule")), body.path("text").textValue());
            work.log("saved " + saved.rule().id() + " v" + saved.number());
            send(ctx, Json.version(saved));
        });
        routes.post("/api/rules/publish", ctx -> {
            JsonNode body = body(ctx);
            work.rules.publish(text(body, "id"), body.path("version").asInt());
            work.useActiveRules();
            send(ctx, Json.history(work.rules.get(text(body, "id"))));
        });
        routes.post("/api/rules/retire", ctx -> {
            String id = text(body(ctx), "id");
            work.rules.retire(id);
            work.useActiveRules();
            send(ctx, Json.history(work.rules.get(id)));
        });

        routes.get("/api/release", ctx -> send(ctx, release(ctx)));
        routes.get("/api/release/cases", ctx -> send(ctx, boundaryCases(ctx)));
        routes.post("/api/release/replay", ctx -> send(ctx, replay(body(ctx))));
    }

    private static void addErrors(RoutesConfig routes) {
        routes.exception(ApiException.class, (e, ctx) -> error(ctx, 400, List.of(e.getMessage())));
        routes.exception(NoSuchElementException.class, (e, ctx) -> error(ctx, 404, List.of(e.getMessage())));
        routes.exception(RuleFormatException.class, (e, ctx) -> error(ctx, 400, e.problems()));
        routes.exception(JsonProcessingException.class, (e, ctx) ->
                error(ctx, 400, List.of("not valid JSON: " + e.getOriginalMessage())));
        routes.exception(Exception.class, (e, ctx) -> error(ctx, 500, List.of(String.valueOf(e.getMessage()))));
    }

    private static void error(Context ctx, int status, List<String> problems) {
        ObjectNode json = Json.object().put("error", String.join("; ", problems));
        json.set("problems", Json.texts(problems));
        send(ctx.status(status), json);
    }

    private static void send(Context ctx, JsonNode json) {
        ctx.contentType("application/json").result(json.toString());
    }

    private static JsonNode body(Context ctx) throws JsonProcessingException {
        return Json.MAPPER.readTree(ctx.body());
    }

    private static String text(JsonNode body, String field) {
        if (!body.path(field).isTextual() || body.path(field).textValue().isBlank()) {
            throw new ApiException(field + " is missing");
        }
        return body.path(field).textValue();
    }

    private static Quarter quarter(String text) {
        try {
            return Quarter.parse(text == null ? "" : text);
        } catch (IllegalArgumentException e) {
            throw new ApiException(e.getMessage());
        }
    }

    // --- Status and claims

    private ObjectNode status() throws IOException {
        ObjectNode json = Json.object().put("demo", work.folders.demo());
        json.set("files", Json.texts(work.claimFiles()));
        json.set("quarters_in_use", Json.texts(work.inUse()));
        json.set("quarters_at_start", Json.texts(work.folders.quarters()));
        json.set("quarters", Json.texts(work.available()));
        json.set("custom_rules", Json.texts(work.registry.get().customRules().stream().map(CompiledRule::ruleId)
                .toList()));
        json.set("stream", work.stream() == null ? null : work.stream().json());
        json.set("log", Json.texts(work.logLines()));
        return json;
    }

    private ObjectNode findClaim(String file, String id) throws IOException {
        Claim claim = work.findClaim(file, id);
        if (claim == null) {
            throw new NoSuchElementException("there is no claim " + id + " in " + file);
        }
        return Json.results(claim, work.tracing.process(claim, work.registry.get()));
    }

    /** One claim for each kind of result, so that there is something to look at. */
    private ArrayNode examples(String file) throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        for (String kind : List.of("PTP edit", "PTP bypassed", "MUE edit", "Custom rule", "No table version")) {
            found.put(kind, null);
        }
        VersionRegistry tables = work.registry.get();
        int looked = 0;
        try (ClaimReader reader = work.open(file)) {
            for (List<Claim> next = reader.nextClaims(); !next.isEmpty() && looked < EXAMPLE_CLAIMS;
                    next = reader.nextClaims()) {
                looked += next.size();
                for (Claim claim : next) {
                    if (claim.lines().size() <= 6) { // short claims are easier to read
                        for (LineResult result : work.processor.process(claim, tables)) {
                            note(found, claim, result);
                        }
                    }
                }
                if (!found.containsValue(null)) {
                    break;
                }
            }
        }
        ArrayNode json = Json.MAPPER.createArrayNode();
        found.forEach((kind, id) -> {
            if (id != null) {
                json.addObject().put("kind", kind).put("claim_id", id);
            }
        });
        return json;
    }

    private static void note(Map<String, String> found, Claim claim, LineResult result) {
        for (Edit edit : result.edits()) {
            String kind = edit.type() == EditType.CUSTOM ? "Custom rule" : edit.type() + " edit";
            found.putIfAbsent(kind, claim.id());
        }
        if (result.bypasses() > 0) {
            found.putIfAbsent("PTP bypassed", claim.id());
        }
        if (result.status() == LineResult.Status.NO_TABLE_VERSION) {
            found.putIfAbsent("No table version", claim.id());
        }
    }

    /** A claim that somebody typed into the page. */
    private static Claim typedClaim(JsonNode body) {
        List<ClaimLine> lines = new ArrayList<>();
        try {
            ClaimType type = ClaimType.valueOf(text(body, "claim_type"));
            for (JsonNode line : body.path("lines")) {
                int units = line.path("units").asInt();
                if (units < 1) {
                    throw new ApiException("units must be 1 or more");
                }
                String modifiers = line.path("modifiers").asText().replaceAll("[\\s,]+", ",").replaceAll("^,|,$", "");
                lines.add(new ClaimLine(lines.size() + 1, "P1",
                        (int) LocalDate.parse(text(line, "dos")).toEpochDay(),
                        Hcpcs.encode(text(line, "hcpcs").strip().toUpperCase(Locale.ROOT)),
                        Modifiers.parse(modifiers.toUpperCase(Locale.ROOT)), units, 0));
            }
            if (lines.isEmpty()) {
                throw new ApiException("a claim needs at least one line");
            }
            return new Claim("TYPED", "B1", type, lines);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new ApiException(e.getMessage());
        }
    }

    // --- Rules

    private ObjectNode draft(JsonNode body) throws IOException, RuleFormatException {
        String text = text(body, "text");
        String id = body.path("id").isTextual() ? body.get("id").textValue() : work.rules.nextId();
        RuleDrafter.Draft draft = work.drafter.draft(id, text);
        ObjectNode json = check(draft.rule());
        json.set("rule", RuleJson.write(draft.rule()));
        return json.put("source", draft.source().name()).put("note", draft.note());
    }

    private ObjectNode check(Rule rule) throws IOException {
        List<Rule> others = new ArrayList<>();
        for (RuleStore.History other : work.rules.all()) {
            if (!other.id().equals(rule.id())) {
                others.add((other.active() == null ? other.latest() : other.active()).rule());
            }
        }
        ObjectNode json = Json.object();
        json.set("findings", Json.array(RuleAnalyzer.check(rule, others).stream().map(Json::finding).toList()));
        return json;
    }

    private ObjectNode simulate(JsonNode body) throws IOException, RuleFormatException {
        CompiledRule rule = new CompiledRule(RuleJson.parse(body.path("rule")), 1);
        try (ClaimReader reader = work.open(text(body, "file"))) {
            return Json.impact(ImpactSimulator.simulate(rule, reader, work.processor));
        }
    }

    // --- Releases

    private QuarterDiff diff(ClaimType type, Quarter from, Quarter to) throws IOException {
        if (from.compareTo(to) >= 0) {
            throw new ApiException("the first quarter must be before the second one");
        }
        VersionRegistry tables = work.tablesFor(from, to);
        return QuarterDiff.between(tables.find(type, from.firstDay()), tables.find(type, to.firstDay()));
    }

    private static ClaimType claimType(Context ctx) {
        try {
            return ClaimType.valueOf(String.valueOf(ctx.queryParam("claim_type")));
        } catch (IllegalArgumentException e) {
            throw new ApiException("claim_type must be PRA or OPH");
        }
    }

    /** Counts of all changes, and the first ones that match the filter. */
    private ObjectNode release(Context ctx) throws IOException {
        Quarter from = quarter(ctx.queryParam("from"));
        Quarter to = quarter(ctx.queryParam("to"));
        QuarterDiff diff = diff(claimType(ctx), from, to);
        boolean next = Quarter.of(to.firstDay().minusDays(1)).equals(from);
        ObjectNode json = ReleaseJson.write(diff, work.folders.demo() || !next ? List.of()
                : CmsChangeLists.compare(diff, CMS_LISTS.resolve(to.toString())));
        String kind = ctx.queryParam("kind");
        String code = ctx.queryParam("code") == null ? "" : ctx.queryParam("code").strip().toUpperCase(
                Locale.ROOT);
        ArrayNode shown = Json.MAPPER.createArrayNode();
        int matching = 0;
        for (JsonNode change : json.get("changes")) {
            if ((kind == null || kind.isEmpty() || change.get("kind").textValue().equals(kind))
                    && change.get("rule_id").textValue().contains(code)) {
                matching++;
                if (shown.size() < MAX_CHANGES) {
                    shown.add(change);
                }
            }
        }
        json.set("changes", shown);
        return json.put("matching", matching);
    }

    private ArrayNode boundaryCases(Context ctx) throws IOException {
        Quarter from = quarter(ctx.queryParam("from"));
        Quarter to = quarter(ctx.queryParam("to"));
        QuarterDiff diff = diff(claimType(ctx), from, to);
        VersionRegistry tables = work.tablesFor(from, to);
        String ruleId = ctx.queryParam("rule_id");
        List<BoundaryClaims.Case> cases = List.of();
        for (PtpChange change : diff.ptp()) {
            if (change.ruleId().equals(ruleId)) {
                cases = BoundaryClaims.of(change, diff, work.tracing, tables);
            }
        }
        for (MueChange change : diff.mue()) {
            if (change.ruleId().equals(ruleId)) {
                cases = BoundaryClaims.of(change, diff, work.tracing, tables);
            }
        }
        if (cases.isEmpty()) {
            throw new NoSuchElementException(ruleId + " did not change between " + from + " and " + to);
        }
        ArrayNode json = Json.MAPPER.createArrayNode();
        for (BoundaryClaims.Case c : cases) {
            ObjectNode node = json.addObject().put("name", c.name());
            node.set("before", Json.array(c.before().stream().map(Json::result).toList()));
            node.set("after", Json.array(c.after().stream().map(Json::result).toList()));
        }
        return json;
    }

    private ObjectNode replay(JsonNode body) throws IOException {
        Quarter from = quarter(text(body, "from"));
        Quarter to = quarter(text(body, "to"));
        VersionRegistry tables = work.tablesFor(from, to);
        try (ClaimReader reader = work.open(text(body, "file"))) {
            return ReleaseJson.write(Replay.run(reader, work.processor, tables, from, to));
        }
    }
}
