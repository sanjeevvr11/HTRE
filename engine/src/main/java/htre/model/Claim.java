package htre.model;

import java.util.List;

/** A claim and all of its lines. Edits never look past one claim (A-01, A-05). */
public record Claim(String id, String beneId, ClaimType type, List<ClaimLine> lines) {

    public Claim {
        lines = List.copyOf(lines);
    }
}
