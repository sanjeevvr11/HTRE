package htre.config;

import java.util.List;

/** The modifiers that can bypass a PTP edit, from config/ncci_modifiers.yaml. */
public record NcciModifiers(List<String> anatomic, List<String> globalSurgery, List<String> other) {
}
