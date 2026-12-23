package htre.store;

import htre.model.ClaimType;
import htre.model.Quarter;
import htre.model.TableVersion;
import htre.tables.MueTable;
import htre.tables.PtpTable;

/** Both tables for one claim type and quarter. They are only ever loaded together. */
public record TableSet(PtpTable ptp, MueTable mue) {

    public TableSet {
        TableVersion p = ptp.version();
        TableVersion m = mue.version();
        if (p.claimType() != m.claimType() || !p.quarter().equals(m.quarter())) {
            throw new IllegalArgumentException(p + " and " + m + " do not belong together");
        }
    }

    public ClaimType claimType() {
        return ptp.version().claimType();
    }

    public Quarter quarter() {
        return ptp.version().quarter();
    }
}
