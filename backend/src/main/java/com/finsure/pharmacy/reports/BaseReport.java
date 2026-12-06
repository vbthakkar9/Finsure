package com.finsure.pharmacy.reports;

import com.finsure.reporting.ReportDefinition;
import com.finsure.reporting.ReportModel.Area;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Option;
import com.finsure.reporting.ReportModel.Scope;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Common parts of the pharmacy reports. */
abstract class BaseReport implements ReportDefinition {

    /** Store-local business dates come from occurred_at in this zone. */
    static final String ZONE = "Asia/Kolkata";

    static final Option[] PERIOD_UNITS = {new Option("DAY", "Day"), new Option("MONTH", "Month")};

    private final String code;
    private final String title;
    private final String description;
    private final Area area;
    private final String permission;

    BaseReport(String code, String title, String description, Area area, String permission) {
        this.code = code;
        this.title = title;
        this.description = description;
        this.area = area;
        this.permission = permission;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public String description() {
        return description;
    }

    @Override
    public Area area() {
        return area;
    }

    @Override
    public String permission() {
        return permission;
    }

    /** Organization and store ids, the parameters every report query needs. */
    static Map<String, Object> scopeParams(Scope scope) {
        Map<String, Object> p = new HashMap<>();
        p.put("orgId", scope.organizationId());
        p.put("stores", scope.storeIds());
        p.put("today", scope.today());
        return p;
    }

    /** The columns, with the cost columns only when the user may see costs. */
    static List<Column> cols(boolean canSeeCost, List<Column> always, List<Column> cost) {
        List<Column> out = new ArrayList<>(always);
        if (canSeeCost) {
            out.addAll(cost);
        }
        return out;
    }
}
