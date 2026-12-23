package htre.tables;

import htre.model.ClaimType;
import htre.model.Mai;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/**
 * A folder of binary table snapshots, one file per version, such as {@code PTP-PRA-2026Q1.bin}.
 *
 * <p>All numbers are big-endian. Both kinds start with the magic number, the format number and the version name.
 * <ul>
 *   <li>PTP: three row counts, the rationale texts, the row count, then one column after another: pair (long),
 *       effective day (int), deletion day (int), modifier indicator (byte), rationale number (byte).
 *   <li>MUE: the row count, then per row: code (int), value (int), MAI (byte), rationale text.
 * </ul>
 * A CRC-32 of everything before it ends the file.
 */
public final class Snapshots {

    private static final int MAGIC = 0x48545245; // "HTRE"
    private static final int FORMAT = 1;
    private static final Pattern FILE_NAME = Pattern.compile("(PTP|MUE)-(PRA|OPH)-(\\d{4}Q[1-4])\\.bin");

    private final Path folder;

    public Snapshots(Path folder) {
        this.folder = folder;
    }

    public Path file(TableVersion version) {
        return folder.resolve(version + ".bin");
    }

    /** Quarters that have a snapshot for this claim type, for PTP or MUE, oldest first. */
    public List<Quarter> quarters(ClaimType claimType) throws IOException {
        TreeSet<Quarter> quarters = new TreeSet<>();
        if (Files.isDirectory(folder)) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.toList()) {
                    Matcher m = FILE_NAME.matcher(file.getFileName().toString());
                    if (m.matches() && m.group(2).equals(claimType.name())) {
                        quarters.add(Quarter.parse(m.group(3)));
                    }
                }
            }
        }
        return List.copyOf(quarters);
    }

    public void write(PtpTable table) throws IOException {
        write(table.version(), out -> {
            out.writeInt(table.counts().sourceRows());
            out.writeInt(table.counts().notApplicable());
            out.writeInt(table.counts().outsideQuarter());
            out.writeInt(table.rationales.size());
            for (String rationale : table.rationales) {
                out.writeUTF(rationale);
            }
            out.writeInt(table.size());
            ByteBuffer longs = ByteBuffer.allocate(table.size() * Long.BYTES);
            longs.asLongBuffer().put(table.pairs);
            out.write(longs.array());
            ByteBuffer ints = ByteBuffer.allocate(table.size() * Integer.BYTES);
            ints.asIntBuffer().put(table.effectiveDays);
            out.write(ints.array());
            ints.asIntBuffer().put(table.deletionDays);
            out.write(ints.array());
            out.write(table.modifierIndicators);
            out.write(table.rationaleIds);
        });
    }

    public void write(MueTable table) throws IOException {
        write(table.version(), out -> {
            out.writeInt(table.size());
            int[] codes = table.edits().keySet().toIntArray();
            Arrays.sort(codes); // the same table always gives the same file
            for (int code : codes) {
                MueEdit edit = table.find(code);
                out.writeInt(code);
                out.writeInt(edit.value());
                out.writeByte(edit.mai().code());
                out.writeUTF(edit.rationale());
            }
        });
    }

    public PtpTable readPtp(ClaimType claimType, Quarter quarter) throws IOException {
        TableVersion version = new TableVersion(TableType.PTP, claimType, quarter);
        return read(version, in -> {
            PtpTable.Counts counts = new PtpTable.Counts(in.readInt(), in.readInt(), in.readInt());
            int rationaleCount = in.readInt();
            List<String> rationales = new ArrayList<>();
            for (int i = 0; i < rationaleCount; i++) {
                rationales.add(in.readUTF());
            }
            int rows = in.readInt();
            if (rows < 0 || rows != counts.kept()) {
                throw new TableFormatException("row counts do not add up");
            }
            long[] pairs = new long[rows];
            readBytes(in, rows * Long.BYTES).asLongBuffer().get(pairs);
            int[] effectiveDays = new int[rows];
            readBytes(in, rows * Integer.BYTES).asIntBuffer().get(effectiveDays);
            int[] deletionDays = new int[rows];
            readBytes(in, rows * Integer.BYTES).asIntBuffer().get(deletionDays);
            byte[] modifierIndicators = readBytes(in, rows).array();
            byte[] rationaleIds = readBytes(in, rows).array();
            return () -> new PtpTable(version, counts, pairs, effectiveDays, deletionDays, modifierIndicators,
                    rationaleIds, rationales);
        });
    }

    public MueTable readMue(ClaimType claimType, Quarter quarter) throws IOException {
        TableVersion version = new TableVersion(TableType.MUE, claimType, quarter);
        return read(version, in -> {
            int rows = in.readInt();
            MueTable.Builder table = new MueTable.Builder(version);
            for (int i = 0; i < rows; i++) {
                table.add(in.readInt(), new MueEdit(in.readInt(), Mai.ofCode(in.readByte()), in.readUTF().intern()));
            }
            return table::build;
        });
    }

    @FunctionalInterface
    private interface BodyWriter {
        void write(DataOutputStream out) throws IOException;
    }

    /** Reads the body, and returns a step that builds the table once the checksum is known to be right. */
    @FunctionalInterface
    private interface BodyReader<T> {
        Supplier<T> read(DataInputStream in) throws IOException;
    }

    /** Writes to a temporary file and renames it, so that a reader never sees half a snapshot. */
    private void write(TableVersion version, BodyWriter body) throws IOException {
        Files.createDirectories(folder);
        Path target = file(version);
        Path part = target.resolveSibling(target.getFileName() + ".part");
        try {
            CRC32 crc = new CRC32();
            try (DataOutputStream out = new DataOutputStream(new CheckedOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(part), 1 << 16), crc))) {
                out.writeInt(MAGIC);
                out.writeInt(FORMAT);
                out.writeUTF(version.toString());
                body.write(out);
                out.writeInt((int) crc.getValue());
            }
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private <T> T read(TableVersion version, BodyReader<T> body) throws IOException {
        Path file = file(version);
        if (!Files.exists(file)) {
            throw new TableFormatException("no snapshot " + file + ". Run 'htre tables build' first");
        }
        CRC32 crc = new CRC32();
        try (DataInputStream in = new DataInputStream(new CheckedInputStream(
                new BufferedInputStream(Files.newInputStream(file), 1 << 16), crc))) {
            if (in.readInt() != MAGIC) {
                throw new TableFormatException("not an HTRE snapshot");
            }
            int format = in.readInt();
            if (format != FORMAT) {
                throw new TableFormatException("format " + format + " is not supported. Run 'htre tables build' again");
            }
            String name = in.readUTF();
            if (!name.equals(version.toString())) {
                throw new TableFormatException("holds " + name + ", not " + version);
            }
            Supplier<T> table = body.read(in);
            int expected = (int) crc.getValue();
            if (in.readInt() != expected) {
                throw new TableFormatException("checksum does not match");
            }
            return table.get();
        } catch (IOException | IllegalArgumentException e) {
            throw new TableFormatException("cannot read snapshot " + file + ": "
                    + (e.getMessage() == null ? "the file is cut off" : e.getMessage()), e);
        }
    }

    private static ByteBuffer readBytes(DataInputStream in, int length) throws IOException {
        byte[] bytes = in.readNBytes(length);
        if (bytes.length != length) {
            throw new TableFormatException("the file is cut off");
        }
        return ByteBuffer.wrap(bytes);
    }
}
