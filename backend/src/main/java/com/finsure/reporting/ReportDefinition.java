package com.finsure.reporting;

import com.finsure.reporting.ReportModel.Area;
import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.Params;
import com.finsure.reporting.ReportModel.Parameter;
import com.finsure.reporting.ReportModel.Query;
import com.finsure.reporting.ReportModel.Scope;

import java.util.List;

/**
 * A report: its parameters, its columns and its SQL. Modules contribute reports as Spring beans;
 * the engine handles authorization, paging, totals and exports.
 */
public interface ReportDefinition {

    String code();

    String title();

    String description();

    Area area();

    /** Permission needed in a store to see that store's data. */
    String permission();

    List<Parameter> parameters();

    /** Columns for these parameters; cost and margin columns only when {@code canSeeCost}. */
    List<Column> columns(Params params, boolean canSeeCost);

    /** The SQL over the scope's stores. Column aliases must equal the column keys. */
    Query query(Scope scope, Params params);

    /** Whether the report needs a period (from/to). */
    default boolean needsPeriod() {
        return parameters().stream().anyMatch(p -> p.type() == ReportModel.ParameterType.DATE_RANGE);
    }
}
