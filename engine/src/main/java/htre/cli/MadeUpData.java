package htre.cli;

import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Mai;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import htre.tables.MueEdit;
import htre.tables.MueTable;
import htre.tables.PtpTable;
import htre.tables.Snapshots;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/**
 * Tables as large as the CMS ones and claims to match, all made up, to measure speed on a machine without the CMS files.
 *
 * <p>The codes start with X or Z and every edit is random, so the results say nothing about accuracy. The number of lines
 * per claim and the share of lines with an edit are close to {@code claims_1m.tsv}. Codes are spread evenly over the
 * tables, while real claims mostly repeat a few hundred codes, which is easier on the processor's cache.
 */
final class MadeUpData {

    /** How many rows a table gets. The defaults are what one CMS quarter keeps after loading. */
    record Size(int practitionerPairs, int hospitalPairs, int codes, int claimLines) {
        static final Size LIKE_CMS = new Size(1_730_000, 1_400_000, 15_000, 1_000_000);
    }

    private static final long SEED = 2026;
    private static final String RATIONALE = "Made up";
    private static final String[] MODIFIERS = {"", "", "", "", "", "", "59", "LT", "26"};

    private final Random random = new Random(SEED);
    private final Size size;
    private final int[] codes;

    MadeUpData(Size size) {
        this.size = size;
        codes = new int[size.codes()];
        for (int i = 0; i < codes.length; i++) {
            codes[i] = Hcpcs.encode(String.format("%s%04d", i < 10_000 ? "X" : "Z", i % 10_000));
        }
    }

    /** Writes the tables of these quarters into a folder, and claims for them into a file. */
    void write(Path tables, Path claims, List<Quarter> quarters) throws IOException {
        Snapshots snapshots = new Snapshots(tables);
        // The same pairs in every quarter, like most CMS pairs.
        long[] practitioner = randomPairs(size.practitionerPairs());
        long[] hospital = randomPairs(size.hospitalPairs());
        for (Quarter quarter : quarters) {
            writeTables(snapshots, ClaimType.PRA, quarter, practitioner);
            writeTables(snapshots, ClaimType.OPH, quarter, hospital);
        }
        try (BufferedWriter out = Files.newBufferedWriter(claims)) {
            out.write("claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n");
            int lines = 0;
            for (int claim = 1; lines < size.claimLines(); claim++) {
                boolean isHospital = random.nextInt(5) == 0;
                lines += writeClaim(out, claim, isHospital ? "OPH" : "PRA", isHospital ? hospital : practitioner,
                        quarters.get(random.nextInt(quarters.size())));
            }
        }
    }

    private long[] randomPairs(int count) {
        LongOpenHashSet pairs = new LongOpenHashSet(count);
        while (pairs.size() < count) {
            int column1 = randomCode();
            int column2 = randomCode();
            if (column1 != column2) {
                pairs.add(Hcpcs.pairKey(column1, column2));
            }
        }
        return pairs.toLongArray();
    }

    private void writeTables(Snapshots snapshots, ClaimType type, Quarter quarter, long[] pairs) throws IOException {
        PtpTable.Builder ptp = new PtpTable.Builder(new TableVersion(TableType.PTP, type, quarter));
        int effective = (int) quarter.firstDay().toEpochDay();
        for (long pair : pairs) {
            ptp.add(Hcpcs.column1(pair), Hcpcs.column2(pair), effective, PtpTable.NO_DELETION,
                    (int) (pair & 1), RATIONALE);
        }
        snapshots.write(ptp.build());

        MueTable.Builder mue = new MueTable.Builder(new TableVersion(TableType.MUE, type, quarter));
        for (int code : codes) {
            mue.add(code, new MueEdit(1 + code % 4, Mai.ofCode(1 + code % 3), RATIONALE));
        }
        snapshots.write(mue.build());
    }

    /** @return how many lines the claim has: 2.4 on average, a few have more than ten */
    private int writeClaim(BufferedWriter out, int claim, String type, long[] pairs, Quarter quarter)
            throws IOException {
        String date = quarter.firstDay().plusDays(random.nextInt(90)).toString();
        int lines = 1;
        while (random.nextInt(100) < 59) {
            lines++;
        }
        // Random codes rarely form a pair, so some claims get one from the table.
        long pair = lines > 1 && random.nextInt(100) < 45 ? pairs[random.nextInt(pairs.length)] : -1;
        for (int line = 1; line <= lines; line++) {
            int code = pair < 0 || line > 2 ? randomCode() : line == 1 ? Hcpcs.column1(pair) : Hcpcs.column2(pair);
            int units = random.nextInt(4) == 0 ? 1 + random.nextInt(5) : 1;
            out.write("MADEUP" + claim + '\t' + line + "\tB" + claim + "\tP" + claim % 1000 + '\t' + type + '\t' + date
                    + '\t' + Hcpcs.decode(code) + '\t' + MODIFIERS[random.nextInt(MODIFIERS.length)] + '\t' + units
                    + '\t' + (10 + random.nextInt(190)) + ".00\n");
        }
        return lines;
    }

    private int randomCode() {
        return codes[random.nextInt(codes.length)];
    }
}
