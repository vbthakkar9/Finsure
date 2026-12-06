package com.finsure.reporting;

import com.finsure.common.exception.BusinessException;
import com.finsure.reporting.ReportAccess.Snapshot;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Info;
import com.finsure.reporting.ReportModel.Page;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Report catalogue and execution. A report covers the stores where the user holds its
 * permission; cost and margin columns appear only when the user may see costs in all of them.
 */
@Service
public class ReportService {

    public static final String COST_PERMISSION = "INVENTORY_VALUATION_VIEW";
    public static final String EXPORT_PERMISSION = "REPORT_EXPORT";
    static final int MAX_ONLINE_DAYS = 366;
    static final int MAX_EXPORT_DAYS = 3 * 366;

    private final Map<String, ReportDefinition> definitions;
    private final ReportAccess access;
    private final ReportEngine engine;

    public ReportService(List<ReportDefinition> definitions, ReportAccess access, ReportEngine engine) {
        this.definitions = definitions.stream().sorted(Comparator.comparing(ReportDefinition::code))
                .collect(Collectors.toMap(ReportDefinition::code, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        this.access = access;
        this.engine = engine;
    }

    @Transactional(readOnly = true)
    public List<Info> catalogue() {
        Snapshot s = access.snapshot();
        return definitions.values().stream()
                .filter(d -> s.anyStoreHas(d.permission()))
                .map(d -> new Info(d.code(), d.title(), d.description(), d.area(), d.parameters(),
                        !s.storesWith(d.permission()).stream().filter(st -> s.permissionsByStore().get(st)
                                .contains(EXPORT_PERMISSION)).toList().isEmpty()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Page run(String code, Params params, int page, int size) {
        ReportDefinition def = definition(code);
        Scope scope = scope(def, access.snapshot(), params, null, MAX_ONLINE_DAYS);
        int safeSize = Math.min(Math.max(size, 1), 500);
        int safePage = Math.max(page, 0);
        List<Column> columns = def.columns(params, scope.canSeeCost());
        Query q = def.query(scope, params);
        long total = engine.count(q);
        return new Page(columns, engine.page(q, columns, safePage * safeSize, safeSize), engine.totals(q, columns),
                total, safePage, safeSize);
    }

    public ReportDefinition definition(String code) {
        ReportDefinition def = definitions.get(code);
        if (def == null) {
            throw BusinessException.notFound("Report");
        }
        return def;
    }

    /**
     * Authorizes and fixes the stores, the date and the cost visibility of a run. With
     * {@code alsoNeeded} (export) only stores where the user holds both permissions are covered.
     */
    public Scope scope(ReportDefinition def, Snapshot s, Params params, String alsoNeeded, int maxDays) {
        Set<UUID> stores = access.stores(s, def.permission(), params.uuid("storeId"));
        if (alsoNeeded != null) {
            Set<UUID> both = s.storesWith(alsoNeeded);
            both.retainAll(stores);
            if (both.isEmpty()) {
                access.stores(s, alsoNeeded, params.uuid("storeId"));
            }
            stores = both;
        }
        if (def.needsPeriod()) {
            LocalDate from = params.from();
            LocalDate to = params.to();
            if (from == null || to == null) {
                throw BusinessException.badRequest("PERIOD_REQUIRED", "from", "Choose the period");
            }
            if (from.isAfter(to)) {
                throw BusinessException.badRequest("INVALID_PERIOD", "from", "The start date is after the end date");
            }
            if (ChronoUnit.DAYS.between(from, to) > maxDays) {
                throw BusinessException.badRequest("PERIOD_TOO_LONG", "to",
                        "Choose a period of at most " + (maxDays / 366) + " year" + (maxDays > 366 ? "s" : ""));
            }
        }
        return new Scope(s.header().tenantId(), s.header().organizationId(), s.header().userId(), stores,
                access.today(s.header(), stores), s.allHave(stores, COST_PERMISSION));
    }
}
