package htre.tables;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import htre.model.ClaimType;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Finds and parses the raw CMS files under one folder, laid out as {@code ptp/PRA/2026Q1/*.zip} and
 * {@code mue/PRA/2026Q1/*.zip}. Unzipped .txt and .csv files work too.
 */
public final class RawTables {

    /** CMS splits each PTP table over four files, f1 to f4. */
    private static final int PTP_PARTS = 4;
    private static final Pattern PART = Pattern.compile("-f(\\d+)\\.(zip|txt)$");
    /** Such as ccipra-v320r0: version 32.0 is the first quarter of 2026. */
    private static final Pattern PTP_NAME = Pattern.compile("cci(pra|oph)-v(\\d\\d)([0-3])r\\d");
    /** Such as MCR_MUE_PractitionerServices_Eff_01-01-2026. */
    private static final Pattern MUE_NAME =
            Pattern.compile("mue_(practitioner|outpatienthospital)services_eff_(\\d\\d)-01-(\\d{4})");

    private final Path root;

    public RawTables(Path root) {
        this.root = root;
    }

    /** Quarters that have a folder for this claim type, for PTP or MUE, oldest first. */
    public List<Quarter> quarters(ClaimType claimType) throws IOException {
        TreeSet<Quarter> quarters = new TreeSet<>();
        for (TableType tableType : TableType.values()) {
            Path folder = folder(tableType, claimType);
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> children = Files.list(folder)) {
                for (Path child : children.filter(Files::isDirectory).toList()) {
                    quarters.add(Quarter.parse(child.getFileName().toString()));
                }
            }
        }
        return List.copyOf(quarters);
    }

    public PtpTable readPtp(ClaimType claimType, Quarter quarter) throws IOException {
        TableVersion version = new TableVersion(TableType.PTP, claimType, quarter);
        List<Path> files = files(version, ".txt");
        checkParts(version, files);
        PtpTable.Builder table = new PtpTable.Builder(version);
        for (Path file : files) {
            read(file, ".txt", version, (in, source) -> PtpParser.parse(in, source, table::add));
        }
        return table.build();
    }

    public MueTable readMue(ClaimType claimType, Quarter quarter) throws IOException {
        TableVersion version = new TableVersion(TableType.MUE, claimType, quarter);
        List<Path> files = files(version, ".csv");
        if (files.size() != 1) {
            throw new TableFormatException(version + ": expected one file, found " + files);
        }
        MueTable.Builder table = new MueTable.Builder(version);
        read(files.getFirst(), ".csv", version, (in, source) -> MueParser.parse(in, source, table::add));
        return table.build();
    }

    private Path folder(TableType tableType, ClaimType claimType) {
        return root.resolve(tableType.name().toLowerCase(Locale.ROOT)).resolve(claimType.name());
    }

    private List<Path> files(TableVersion version, String extension) throws IOException {
        Path folder = folder(version.tableType(), version.claimType()).resolve(version.quarter().toString());
        List<Path> files = List.of();
        if (Files.isDirectory(folder)) {
            try (Stream<Path> children = Files.list(folder)) {
                files = children
                        .filter(f -> lowerName(f).endsWith(".zip") || lowerName(f).endsWith(extension))
                        .sorted()
                        .toList();
            }
        }
        if (files.isEmpty()) {
            throw new TableFormatException(version + ": no files in " + folder);
        }
        return files;
    }

    /** A missing part would silently drop a quarter of the edits. A table in one unnumbered file is fine. */
    private static void checkParts(TableVersion version, List<Path> files) throws TableFormatException {
        List<Integer> parts = new ArrayList<>();
        for (Path file : files) {
            Matcher m = PART.matcher(lowerName(file));
            if (m.find()) {
                parts.add(Integer.parseInt(m.group(1)));
            }
        }
        boolean singleFile = files.size() == 1 && parts.isEmpty();
        boolean allParts = files.size() == PTP_PARTS
                && parts.stream().distinct().filter(p -> p >= 1 && p <= PTP_PARTS).count() == PTP_PARTS;
        if (!singleFile && !allParts) {
            throw new TableFormatException(version + ": expected files f1 to f" + PTP_PARTS + ", found "
                    + files.stream().map(f -> f.getFileName().toString()).toList());
        }
    }

    @FunctionalInterface
    private interface Parser {
        void parse(BufferedReader in, String source) throws IOException;
    }

    private static void read(Path file, String extension, TableVersion version, Parser parser) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            if (!lowerName(file).endsWith(".zip")) {
                readText(in, file.getFileName().toString(), version, parser);
                return;
            }
            // Each zip holds the same table as text and as .xlsx.
            ZipInputStream zip = new ZipInputStream(in);
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().toLowerCase(Locale.ROOT).endsWith(extension)) {
                    readText(zip, file.getFileName() + "!" + entry.getName(), version, parser);
                    return;
                }
            }
            throw new TableFormatException(file + ": no " + extension + " file inside");
        }
    }

    private static void readText(InputStream in, String source, TableVersion version, Parser parser)
            throws IOException {
        checkName(source, version);
        parser.parse(new BufferedReader(new InputStreamReader(in, ISO_8859_1), 1 << 16), source);
    }

    /** Catches a file saved in the wrong folder, when it has a name that CMS gives. */
    static void checkName(String source, TableVersion version) throws TableFormatException {
        String name = source.toLowerCase(Locale.ROOT);
        ClaimType claimType;
        Quarter quarter;
        Matcher ptp = PTP_NAME.matcher(name);
        Matcher mue = MUE_NAME.matcher(name);
        if (version.tableType() == TableType.PTP && ptp.find()) {
            claimType = ptp.group(1).equals("pra") ? ClaimType.PRA : ClaimType.OPH;
            quarter = new Quarter(1994 + Integer.parseInt(ptp.group(2)), 1 + Integer.parseInt(ptp.group(3)));
        } else if (version.tableType() == TableType.MUE && mue.find()) {
            claimType = mue.group(1).equals("practitioner") ? ClaimType.PRA : ClaimType.OPH;
            quarter = new Quarter(Integer.parseInt(mue.group(3)), (Integer.parseInt(mue.group(2)) + 2) / 3);
        } else {
            return;
        }
        if (claimType != version.claimType() || !quarter.equals(version.quarter())) {
            throw new TableFormatException(source + " is for " + claimType + " " + quarter
                    + ", but it is in the folder for " + version);
        }
    }

    private static String lowerName(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT);
    }
}
