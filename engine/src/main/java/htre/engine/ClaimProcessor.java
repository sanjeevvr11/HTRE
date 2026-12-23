package htre.engine;

import htre.config.EngineConfig;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.LineResult;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Checks one claim against the tables of its dates of service. Has no state, so threads can share it. */
public final class ClaimProcessor {

    private final PtpChecker ptpChecker;
    private final MueChecker mueChecker = new MueChecker();
    private final CustomRuleChecker customRuleChecker = new CustomRuleChecker();
    private final boolean tracing;

    private record ProviderAndDate(String providerId, int dosDay) {
    }

    /** @param tracing whether to record why each matching rule fired or not */
    public ClaimProcessor(EngineConfig config, boolean tracing) {
        this.ptpChecker = new PtpChecker(new ModifierRules(config.ptp(), config.modifiers()),
                config.ptp().deletionDateInclusive());
        this.tracing = tracing;
    }

    /**
     * @param registry the tables and custom rules for the whole claim. Passing it in keeps a claim on one set of versions
     * @return one result per line, in line order
     */
    public List<LineResult> process(Claim claim, VersionRegistry registry) {
        List<LineResult> results = new ArrayList<>(claim.lines().size());
        for (ClaimLine line : claim.lines()) {
            results.add(new LineResult(claim, line, tracing));
        }
        for (List<LineResult> group : groups(results)) {
            check(group, registry.find(claim.type(), group.getFirst().line().dosDay()));
            customRuleChecker.check(group, registry.customRules());
        }
        return results;
    }

    private void check(List<LineResult> group, TableSet tables) {
        if (tables == null) {
            group.forEach(LineResult::noTableVersion);
            return;
        }
        group.forEach(result -> result.checkedWith(tables.quarter()));
        ptpChecker.check(group, tables.ptp());
        mueChecker.check(group, tables.mue());
    }

    /** Splits the lines by provider and date of service. Nearly every claim is a single group. */
    private static Collection<List<LineResult>> groups(List<LineResult> results) {
        if (isOneGroup(results)) {
            return List.of(results);
        }
        Map<ProviderAndDate, List<LineResult>> groups = new LinkedHashMap<>();
        for (LineResult result : results) {
            groups.computeIfAbsent(new ProviderAndDate(result.line().providerId(), result.line().dosDay()),
                    key -> new ArrayList<>()).add(result);
        }
        return groups.values();
    }

    private static boolean isOneGroup(List<LineResult> results) {
        ClaimLine first = results.getFirst().line();
        for (LineResult result : results) {
            ClaimLine line = result.line();
            if (line.dosDay() != first.dosDay() || !line.providerId().equals(first.providerId())) {
                return false;
            }
        }
        return true;
    }
}
