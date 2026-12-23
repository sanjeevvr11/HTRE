package htre.stream;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.util.MinimalPrettyPrinter;
import htre.model.Edit;
import htre.model.LineResult;
import htre.model.TableVersion;
import htre.model.TraceEntry;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;

/** Turns line results into JSON, one object per line (CLAUDE.md section 3.5). */
final class ResultWriter implements Closeable {

    private static final JsonFactory JSON = new JsonFactory();

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream(1 << 17);
    private final JsonGenerator json;

    ResultWriter() throws IOException {
        json = JSON.createGenerator(bytes);
        json.setPrettyPrinter(new MinimalPrettyPrinter("\n"));
    }

    void write(LineResult result) throws IOException {
        json.writeStartObject();
        json.writeStringField("claim_id", result.claim().id());
        json.writeNumberField("line_no", result.line().lineNo());
        json.writeStringField("result", result.status().name());
        json.writeArrayFieldStart("edits");
        for (Edit edit : result.edits()) {
            json.writeStartObject();
            json.writeStringField("edit_type", edit.type().name());
            json.writeStringField("rule_id", edit.ruleId());
            writeVersion(edit.version());
            json.writeStringField("detail", edit.detail());
            if (edit.groupId() != null) {
                json.writeStringField("group_id", edit.groupId());
            }
            json.writeEndObject();
        }
        json.writeEndArray();
        if (result.tracing()) {
            json.writeArrayFieldStart("trace");
            for (TraceEntry entry : result.trace()) {
                json.writeStartObject();
                json.writeStringField("rule_id", entry.ruleId());
                writeVersion(entry.version());
                json.writeStringField("outcome", entry.outcome().name());
                json.writeStringField("reason", entry.reason());
                json.writeEndObject();
            }
            json.writeEndArray();
        }
        json.writeEndObject();
    }

    /** Custom rules do not come from a table. Their version is part of the rule ID. */
    private void writeVersion(TableVersion version) throws IOException {
        json.writeStringField("table_version", version == null ? null : version.toString());
    }

    /** Everything written so far. Every object, also the last, ends with a newline. */
    byte[] finish() throws IOException {
        json.flush();
        if (bytes.size() > 0) {
            bytes.write('\n');
        }
        return bytes.toByteArray();
    }

    @Override
    public void close() throws IOException {
        json.close();
    }
}
