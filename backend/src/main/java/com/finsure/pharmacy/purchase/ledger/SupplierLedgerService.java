package com.finsure.pharmacy.purchase.ledger;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.purchase.PurchaseSupport;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.LedgerEntry;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OutstandingInvoice;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.SupplierLedger;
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
 * The supplier (payable) ledger: opening balance, invoices (credit), returns and payments
 * (debit), payment cancellations (credit), with a running balance; plus outstanding invoices.
 * At organization level with access to every store it is the supplier's complete account,
 * starting from the supplier's opening balance. Otherwise it covers the stores the user may see
 * and starts from zero.
 */
@Service
@RequiredArgsConstructor
public class SupplierLedgerService {

    private final PurchaseSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public SupplierLedger ledger(UUID supplierId, LocalDate from, LocalDate to) {
        InventorySupport inv = support.inventory();
        AuthorizedContext header = inv.headerContext();
        Set<UUID> stores = inv.storesWith(header, PurchaseSupport.LEDGER_VIEW, null);
        Map<String, Object> supplier = jdbc.query("""
                        SELECT name, code, opening_balance FROM suppliers WHERE id = :id AND organization_id = :orgId""",
                Map.of("id", supplierId, "orgId", header.organizationId()),
                rs -> rs.next() ? Map.of("name", rs.getString("name"), "code", rs.getString("code"),
                        "opening", rs.getBigDecimal("opening_balance")) : null);
        if (supplier == null) {
            throw BusinessException.notFound("Supplier");
        }
        Integer orgStores = jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = :orgId",
                Map.of("orgId", header.organizationId()), Integer.class);
        boolean orgWide = header.storeId() == null && orgStores != null && stores.size() == orgStores;
        LocalDate today = inv.today(InventorySupport.withStore(header, header.storeId()));
        LocalDate start = from == null ? today.minusDays(365) : from;
        LocalDate end = to == null ? today : to;

        MapSqlParameterSource params = new MapSqlParameterSource().addValue("supplierId", supplierId)
                .addValue("stores", stores).addValue("start", start).addValue("end", end).addValue("today", today);
        BigDecimal before = jdbc.queryForObject("""
                        SELECT coalesce(sum(credit - debit), 0) FROM supplier_ledger_entries
                        WHERE supplier_id = :supplierId AND store_id IN (:stores) AND entry_date < :start""",
                params, BigDecimal.class);
        BigDecimal opening = (orgWide ? (BigDecimal) supplier.get("opening") : BigDecimal.ZERO).add(before);

        List<LedgerEntry> entries = new ArrayList<>();
        BigDecimal[] running = {opening};
        BigDecimal[] totals = {BigDecimal.ZERO, BigDecimal.ZERO};
        jdbc.query("""
                        SELECT e.*, s.name AS store_name FROM supplier_ledger_entries e JOIN stores s ON s.id = e.store_id
                        WHERE e.supplier_id = :supplierId AND e.store_id IN (:stores)
                          AND e.entry_date >= :start AND e.entry_date <= :end
                        ORDER BY e.entry_date, e.seq""",
                params, rs -> {
                    BigDecimal debit = rs.getBigDecimal("debit");
                    BigDecimal credit = rs.getBigDecimal("credit");
                    running[0] = running[0].add(credit).subtract(debit);
                    totals[0] = totals[0].add(credit);
                    totals[1] = totals[1].add(debit);
                    entries.add(new LedgerEntry(rs.getObject("id", UUID.class), rs.getObject("entry_date", LocalDate.class),
                            rs.getString("entry_type"), rs.getString("reference_type"),
                            rs.getObject("reference_id", UUID.class), rs.getString("reference_no"),
                            rs.getString("store_name"), rs.getString("narration"), debit, credit, running[0]));
                });

        List<OutstandingInvoice> outstanding = jdbc.query("""
                        SELECT i.id, i.doc_no, i.supplier_invoice_no, i.supplier_invoice_date, i.due_date, s.name AS store_name,
                               i.net_amount, i.paid_amount, i.returned_amount,
                               i.net_amount - i.paid_amount - i.returned_amount AS outstanding
                        FROM purchase_invoices i JOIN stores s ON s.id = i.store_id
                        WHERE i.supplier_id = :supplierId AND i.store_id IN (:stores) AND i.status = 'POSTED'
                          AND i.net_amount - i.paid_amount - i.returned_amount > 0
                        ORDER BY i.due_date, i.doc_no""",
                params, (rs, i) -> {
                    LocalDate due = rs.getObject("due_date", LocalDate.class);
                    return new OutstandingInvoice(rs.getObject("id", UUID.class), rs.getString("doc_no"),
                            rs.getString("supplier_invoice_no"), rs.getObject("supplier_invoice_date", LocalDate.class),
                            due, rs.getString("store_name"), rs.getBigDecimal("net_amount"),
                            rs.getBigDecimal("paid_amount"), rs.getBigDecimal("returned_amount"),
                            rs.getBigDecimal("outstanding"), due != null && due.isBefore(today));
                });
        BigDecimal overdue = outstanding.stream().filter(OutstandingInvoice::overdue).map(OutstandingInvoice::outstanding)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SupplierLedger(supplierId, (String) supplier.get("name"), (String) supplier.get("code"), orgWide,
                opening, totals[0], totals[1], running[0], overdue, entries, outstanding);
    }
}
