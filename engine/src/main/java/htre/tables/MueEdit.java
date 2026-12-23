package htre.tables;

import htre.model.Mai;

/** The unit limit of one code. Units equal to the value are fine; more than the value fires. */
public record MueEdit(int value, Mai mai, String rationale) {
}
