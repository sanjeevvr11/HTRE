package htre.engine;

import htre.config.NcciModifiers;
import htre.config.PtpSettings;
import htre.model.ClaimLine;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Decides whether the modifiers on a code pair bypass a PTP edit with modifier indicator 1. Immutable. */
public final class ModifierRules {

    private static final Set<String> DISTINCT_SERVICE = Set.of("59", "XE", "XP", "XS", "XU");
    /** Evaluation and management codes, and weekly radiation treatment management (A-08). */
    private static final int FIRST_EM = 99202;
    private static final int LAST_EM = 99499;
    private static final String RADIATION_MANAGEMENT = "77427";

    private final PtpSettings settings;
    /** Each NCCI-associated modifier has one bit. Position = {@link Modifiers#packOne}; 0 for all others. */
    private final long[] bits = new long[Modifiers.LIMIT];
    private final List<String> names = new ArrayList<>();
    private final long anatomic;
    private final long distinctService;
    private final IntOpenHashSet noDistinctService = new IntOpenHashSet();

    public ModifierRules(PtpSettings settings, NcciModifiers modifiers) {
        this.settings = settings;
        anatomic = register(modifiers.anatomic());
        register(modifiers.globalSurgery());
        register(modifiers.other());
        long distinct = 0;
        for (String modifier : DISTINCT_SERVICE) {
            distinct |= bits[Modifiers.packOne(modifier)];
        }
        distinctService = distinct;
        for (int code = FIRST_EM; code <= LAST_EM; code++) {
            noDistinctService.add(Hcpcs.encode(Integer.toString(code)));
        }
        noDistinctService.add(Hcpcs.encode(RADIATION_MANAGEMENT));
    }

    private long register(List<String> modifiers) {
        long mask = 0;
        for (String modifier : modifiers) {
            if (names.size() == Long.SIZE) {
                throw new IllegalArgumentException("more than " + Long.SIZE + " NCCI-associated modifiers");
            }
            int packed = Modifiers.packOne(modifier);
            if (bits[packed] != 0) {
                throw new IllegalArgumentException("modifier " + modifier + " is listed twice");
            }
            bits[packed] = 1L << names.size();
            mask |= bits[packed];
            names.add(modifier);
        }
        return mask;
    }

    /** @return the modifiers that bypass the edit, readable with {@link #names}, or 0 if none do */
    long bypassing(ClaimLine column1, ClaimLine column2) {
        long first = usable(column1);
        long second = usable(column2);
        long candidates = settings.column2Only() ? second : first | second;
        if (settings.sameAnatomicModifierBlocksBypass()) {
            candidates &= ~(first & second & anatomic);
        }
        return candidates;
    }

    /** The NCCI-associated modifiers that count on this line. */
    private long usable(ClaimLine line) {
        if (line.modifiers() == 0) {
            return 0;
        }
        long mask = 0;
        for (int i = 0; i < Modifiers.MAX; i++) {
            mask |= bits[Modifiers.at(line.modifiers(), i)];
        }
        if (settings.ignoreDistinctServiceOnEm() && noDistinctService.contains(line.hcpcs())) {
            mask &= ~distinctService;
        }
        return mask;
    }

    String names(long mask) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if ((mask & 1L << i) != 0) {
                text.append(text.isEmpty() ? "" : ", ").append(names.get(i));
            }
        }
        return text.toString();
    }
}
