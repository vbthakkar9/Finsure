package com.finsure.pharmacy.sales.receipt;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.sales.SalesSupport;
import com.finsure.pharmacy.sales.dto.SalesDtos.CustomerLedger;
import com.finsure.pharmacy.sales.dto.SalesDtos.LedgerEntry;
import com.finsure.pharmacy.sales.dto.SalesDtos.OutstandingInvoice;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The customer (receivable) ledger: opening balance, credit sales (debit), credit notes and
 * receipts (credit), receipt cancellations (debit), with a running balance; and the credit
 * invoices still outstanding (due after the customer's credit days). Organization-wide with
 * access to every store; otherwise the user's stores only, starting from zero.
 */
@Service
@RequiredArgsConstructor
public class CustomerLedgerService {

    private final SalesSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public CustomerLedger ledger(UUID customerId, LocalDate from, LocalDate to) {
        InventorySupport inv = support.inventory();
        AuthorizedContext header = inv.headerContext();
        Set<UUID> stores = inv.storesWith(header, SalesSupport.LEDGER_VIEW, null);
        Map<String, Object> c = jdbc.query("""
                        SELECT name, code, mobile, opening_balance, credit_limit, credit_days FROM customers
                        WHERE id = :id AND organization_id = :orgId""",
                Map.of("id", customerId, "orgId", header.organizationId()),
                rs -> rs.next() ? Map.of("name", rs.getString("name"), "code", rs.getString("code"),
                        "mobile", rs.getString("mobile") == null ? "" : rs.getString("mobile"),
                        "opening", rs.getBigDecimal("opening_balance"), "limit", rs.getBigDecimal("credit_limit"),
                        "days", rs.getInt("credit_days")) : null);
        if (c == null) {
            throw BusinessException.notFound("Customer");
        }
        Integer orgStores = jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = :orgId",
                Map.of("orgId", header.organizationId()), Integer.class);
        boolean orgWide = header.storeId() == null && orgStores != null && stores.size() == orgStores;
        LocalDate today = inv.today(InventorySupport.withStore(header, header.storeId()));
        LocalDate start = from == null ? today.minusDays(365) : from;
        LocalDate end = to == null ? today : to;
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("customerId", customerId)
                .addValue("stores", stores).addValue("start", start).addValue("end", end);
        BigDecimal before = jdbc.queryForObject("""
                        SELECT coalesce(sum(debit - credit), 0) FROM customer_ledger_entries
                        WHERE customer_id = :customerId AND store_id IN (:stores) AND entry_date < :start""",
                params, BigDecimal.class);
        BigDecimal opening = (orgWide ? (BigDecimal) c.get("opening") : BigDecimal.ZERO).add(before);
        List<LedgerEntry> entries = new ArrayList<>();
        BigDecimal[] run = {opening, BigDecimal.ZERO, BigDecimal.ZERO};
        jdbc.query("""
                        SELECT e.*, s.name AS store_name FROM customer_ledger_entries e JOIN stores s ON s.id = e.store_id
                        WHERE e.customer_id = :customerId AND e.store_id IN (:stores)
                          AND e.entry_date >= :start AND e.entry_date <= :end
                        ORDER BY e.entry_date, e.seq""",
                params, rs -> {
                    BigDecimal debit = rs.getBigDecimal("debit");
                    BigDecimal credit = rs.getBigDecimal("credit");
                    run[0] = run[0].add(debit).subtract(credit);
                    run[1] = run[1].add(debit);
                    run[2] = run[2].add(credit);
                    entries.add(new LedgerEntry(rs.getObject("id", UUID.class), rs.getObject("entry_date", LocalDate.class),
                            rs.getString("entry_type"), rs.getString("reference_type"),
                            rs.getObject("reference_id", UUID.class), rs.getString("reference_no"),
                            rs.getString("store_name"), rs.getString("narration"), debit, credit, run[0]));
                });
        int days = (Integer) c.get("days");
        List<OutstandingInvoice> outstanding = jdbc.query("""
                        SELECT i.id, i.invoice_no, i.invoice_date, s.name AS store_name, i.credit_amount, i.received_amount,
                               i.credited_amount, i.credit_amount - i.received_amount - i.credited_amount AS outstanding
                        FROM sales_invoices i JOIN stores s ON s.id = i.store_id
                        WHERE i.customer_id = :customerId AND i.store_id IN (:stores)
                          AND i.credit_amount - i.received_amount - i.credited_amount > 0
                        ORDER BY i.invoice_date, i.invoice_no""",
                params, (rs, i) -> {
                    LocalDate date = rs.getObject("invoice_date", LocalDate.class);
                    LocalDate due = date.plusDays(days);
                    return new OutstandingInvoice(rs.getObject("id", UUID.class), rs.getString("invoice_no"), date, due,
                            rs.getString("store_name"), rs.getBigDecimal("credit_amount"),
                            rs.getBigDecimal("received_amount"), rs.getBigDecimal("credited_amount"),
                            rs.getBigDecimal("outstanding"), due.isBefore(today));
                });
        BigDecimal overdue = outstanding.stream().filter(OutstandingInvoice::overdue)
                .map(OutstandingInvoice::outstanding).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CustomerLedger(customerId, (String) c.get("name"), (String) c.get("code"), (String) c.get("mobile"),
                orgWide, (BigDecimal) c.get("limit"), opening, run[1], run[2], run[0], overdue, entries, outstanding);
    }
}
