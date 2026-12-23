package htre.release;

import static java.nio.charset.StandardCharsets.UTF_8;

import htre.model.ClaimType;
import htre.model.Hcpcs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Compares a {@link QuarterDiff} with the lists of changes that CMS publishes for each quarter. The lists name every
 * changed pair or code, so the check covers each entry, not only the counts.
 */
public final class CmsChangeLists {

    /** @param onlyOurs entries that CMS does not list */
    public record Comparison(String list, int ours, int cms, int onlyOurs, int onlyCms) {

        public boolean same() {
            return onlyOurs == 0 && onlyCms == 0;
        }
    }

    /** The copyright notice and the header never look like these. */
    private static final Pattern PTP_ROW = Pattern.compile("([0-9A-Z]{5})\\t([0-9A-Z]{5})\\t([019])\\s*");
    private static final Pattern MUE_ROW = Pattern.compile("([0-9A-Z]{5})\\t(\\d+)\\s*");

    private CmsChangeLists() {
    }

    /**
     * @param folder the CMS zips for the newer quarter
     * @return one comparison per list, or an empty list if the folder is missing
     */
    public static List<Comparison> compare(QuarterDiff diff, Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        String ptp = diff.claimType() == ClaimType.PRA ? "MCR_NCCI_(?!OCE)" : "MCR_NCCI_OCE_";
        String mue = "MCR_MUE_" + diff.claimType() + "_";
        List<Comparison> found = new ArrayList<>();
        found.add(compare("PTP additions", ptp(diff, c -> c.kind() == PtpChange.Kind.ADDED),
                read(folder, ptp + "Additions", PTP_ROW)));
        found.add(compare("PTP deletions", ptp(diff, c -> c.kind() == PtpChange.Kind.DELETED),
                read(folder, ptp + "Deletions", PTP_ROW)));
        found.add(compare("PTP modifier indicators", ptp(diff, c -> c.kind() == PtpChange.Kind.INDICATOR),
                read(folder, ptp + "CCMIChgs", PTP_ROW)));
        found.add(compare("MUE additions", mue(diff, c -> c.before() == null),
                read(folder, mue + "Additions", MUE_ROW)));
        found.add(compare("MUE deletions", mue(diff, c -> c.after() == null),
                read(folder, mue + "Deletions", MUE_ROW)));
        found.add(compare("MUE revisions", mue(diff, c -> c.before() != null && c.after() != null),
                read(folder, mue + "Revisions", MUE_ROW)));
        return found;
    }

    /** Written like a row of the list. A deleted edit shows its old value, every other one its new value. */
    private static Set<String> ptp(QuarterDiff diff, Predicate<PtpChange> kind) {
        return diff.ptp().stream().filter(kind).map(c -> Hcpcs.decode(c.column1()) + " " + Hcpcs.decode(c.column2())
                + " " + (c.after() == null ? c.before() : c.after())).collect(Collectors.toSet());
    }

    private static Set<String> mue(QuarterDiff diff, Predicate<MueChange> kind) {
        return diff.mue().stream().filter(kind).map(c -> Hcpcs.decode(c.hcpcs()) + " "
                + (c.after() == null ? c.before() : c.after()).value()).collect(Collectors.toSet());
    }

    private static Comparison compare(String list, Set<String> ours, Set<String> cms) {
        return new Comparison(list, ours.size(), cms.size(), (int) ours.stream().filter(e -> !cms.contains(e)).count(),
                (int) cms.stream().filter(e -> !ours.contains(e)).count());
    }

    private static Set<String> read(Path folder, String name, Pattern row) throws IOException {
        Pattern file = Pattern.compile("(?:.*/)?" + name + ".*\\.txt");
        Set<String> entries = new TreeSet<>();
        int files = 0;
        try (Stream<Path> zips = Files.list(folder)) {
            for (Path zip : zips.filter(p -> p.toString().endsWith(".zip")).sorted().toList()) {
                try (ZipFile content = new ZipFile(zip.toFile())) {
                    for (Enumeration<? extends ZipEntry> e = content.entries(); e.hasMoreElements(); ) {
                        ZipEntry entry = e.nextElement();
                        if (file.matcher(entry.getName()).matches()) {
                            files++;
                            String text = new String(content.getInputStream(entry).readAllBytes(), UTF_8);
                            text.lines().forEach(line -> addRow(line, row, entries));
                        }
                    }
                }
            }
        }
        if (files != 1) {
            throw new IOException("expected one CMS list like " + name + " in " + folder + ", found " + files);
        }
        return entries;
    }

    private static void addRow(String line, Pattern row, Set<String> entries) {
        Matcher m = row.matcher(line);
        if (m.matches()) {
            List<String> fields = new ArrayList<>();
            for (int i = 1; i <= m.groupCount(); i++) {
                fields.add(m.group(i));
            }
            entries.add(String.join(" ", fields));
        }
    }
}
