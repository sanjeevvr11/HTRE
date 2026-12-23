package htre.model;

/**
 * An edit that fired on a claim line.
 *
 * @param ruleId {@code PTP:<column 1>:<column 2>} or {@code MUE:<code>}
 * @param detail a sentence that explains it
 * @param groupId shared by all lines of one date of service MUE edit, otherwise null
 */
public record Edit(EditType type, String ruleId, TableVersion version, String detail, String groupId) {
}
