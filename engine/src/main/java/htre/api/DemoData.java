package htre.api;

import htre.model.ClaimType;
import htre.model.Quarter;
import htre.tables.RawTables;
import htre.tables.Snapshots;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Made-up tables and claims, so that the page works on a fresh clone without any CMS file. */
final class DemoData {

    private static final Path MINI_TABLES = Path.of("testdata", "mini_tables");
    private static final Path FOLDER = Path.of("data", "demo");
    private static final Quarter FIRST = Quarter.parse("2026Q1");
    private static final Quarter SECOND = Quarter.parse("2026Q2");
    private static final int CLAIMS = 150_000;
    private static final long SEED = 2026;

    /** The codes in the synthetic tables that take part in an edit, and one that does not. */
    private static final String[] CODES = {"X1001", "X1002", "X1003", "X1005", "X1007", "X2001", "X2002", "X3001",
        "X3002", "X4001", "X4002", "X4003", "X4004", "X5001", "X5002", "Y0001"};
    private static final String[] MODIFIERS = {"", "", "", "", "59", "LT", "RT", "26"};

    private DemoData() {
    }

    /** Writes the files if they are not there yet. The second quarter is left for loading while claims run. */
    static Workspace.Folders prepare() throws IOException {
        Workspace.Folders folders = new Workspace.Folders(true, FOLDER.resolve("tables"), FOLDER.resolve("claims"),
                FOLDER.resolve("rules"), List.of(FIRST));
        RawTables raw = new RawTables(MINI_TABLES);
        Snapshots snapshots = new Snapshots(folders.tables());
        for (ClaimType type : ClaimType.values()) {
            for (Quarter quarter : List.of(FIRST, SECOND)) {
                snapshots.write(raw.readPtp(type, quarter));
                snapshots.write(raw.readMue(type, quarter));
            }
        }
        Path claims = folders.claims().resolve("claims_demo.tsv");
        if (!Files.exists(claims)) {
            Files.createDirectories(folders.claims());
            Path part = folders.claims().resolve("claims_demo.part");
            writeClaims(part);
            Files.move(part, claims);
        }
        return folders;
    }

    private static void writeClaims(Path file) throws IOException {
        Random random = new Random(SEED);
        try (BufferedWriter out = Files.newBufferedWriter(file)) {
            out.write("claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n");
            for (int claim = 1; claim <= CLAIMS; claim++) {
                String type = random.nextInt(4) == 0 ? "OPH" : "PRA";
                String date = FIRST.firstDay().plusDays(random.nextInt(181)).toString();
                int lines = 1 + random.nextInt(4);
                for (int line = 1; line <= lines; line++) {
                    // Half of the lines use the code without edits, so that most lines pass.
                    String code = random.nextBoolean() ? "Y0001" : CODES[random.nextInt(CODES.length)];
                    int units = random.nextInt(5) == 0 ? 1 + random.nextInt(4) : 1;
                    out.write(String.format(Locale.ROOT, "DEMO-%d\t%d\tB%d\tP%d\t%s\t%s\t%s\t%s\t%d\t%d.00\n", claim, line,
                            claim, claim % 100, type, date, code, MODIFIERS[random.nextInt(MODIFIERS.length)], units,
                            10 + random.nextInt(190)));
                }
            }
        }
    }
}
