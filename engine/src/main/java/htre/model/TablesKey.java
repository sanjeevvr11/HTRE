package htre.model;

import java.util.Comparator;

/** The tables that a claim line needs: those of its claim type, for the quarter of its date of service. */
public record TablesKey(Quarter quarter, ClaimType claimType) implements Comparable<TablesKey> {

    private static final Comparator<TablesKey> ORDER =
            Comparator.comparing(TablesKey::quarter).thenComparing(TablesKey::claimType);

    @Override
    public int compareTo(TablesKey other) {
        return ORDER.compare(this, other);
    }

    @Override
    public String toString() {
        return claimType + "-" + quarter;
    }
}
