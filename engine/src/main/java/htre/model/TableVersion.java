package htre.model;

/** Identifies one table, such as {@code PTP-PRA-2026Q1}. Every fired edit reports it. */
public record TableVersion(TableType tableType, ClaimType claimType, Quarter quarter) {

    @Override
    public String toString() {
        return tableType + "-" + claimType + "-" + quarter;
    }
}
