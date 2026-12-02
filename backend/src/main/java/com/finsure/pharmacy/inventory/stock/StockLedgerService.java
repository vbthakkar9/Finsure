package com.finsure.pharmacy.inventory.stock;

import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.inventory.stock.StockPosting.Line;
import com.finsure.pharmacy.inventory.stock.StockPosting.Movement;
import com.finsure.pharmacy.inventory.stock.StockPosting.NewBatch;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * The only writer of stock. Every change of a batch quantity or a stock balance is written here
 * together with its stock_movements row, inside the caller's transaction.
 *
 * <p>Locking: all affected balance rows are locked first (ordered by store and product), then the
 * existing batches (ordered by id). New batches are created or matched while their product's
 * balance row is locked, so two postings can't create the same batch twice. The fixed order keeps
 * concurrent postings (including transfers between two stores) free of deadlocks.
 */
@Service
@RequiredArgsConstructor
public class StockLedgerService {

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Movement> post(StockPosting posting) {
        if (posting.lines().isEmpty()) {
            return List.of();
        }
        Map<UUID, BatchRow> existing = loadExisting(posting);
        Map<StoreProduct, BalanceRow> balances = lockBalances(posting, existing);
        lockBatches(existing);

        Map<UUID, BatchRow> touched = new LinkedHashMap<>();
        List<Movement> movements = new ArrayList<>();
        for (Line line : posting.lines()) {
            BatchRow batch = line.batchId() != null ? existing.get(line.batchId())
                    : known(existing, findOrCreate(posting, line.storeId(), line.newBatch(), line.type()));
            BalanceRow balance = balances.get(new StoreProduct(batch.storeId, batch.productId));

            BigDecimal quantity;
            MovementType type;
            if (line.countedQuantity() != null) {
                quantity = line.countedQuantity().subtract(batch.available);
                if (quantity.signum() == 0) {
                    continue;
                }
                type = quantity.signum() > 0 ? MovementType.COUNT_GAIN : MovementType.COUNT_LOSS;
            } else {
                quantity = Objects.requireNonNull(line.quantity());
                type = Objects.requireNonNull(line.type());
                if (quantity.signum() == 0) {
                    continue;
                }
            }
            if (quantity.signum() > 0 && type.isReceipt() && batch.expiry.isBefore(posting.today())) {
                throw BusinessException.badRequest("BATCH_EXPIRED", "Batch " + batch.batchNo + " has expired");
            }
            BigDecimal after = batch.available.add(quantity);
            if (after.signum() < 0) {
                throw new BusinessException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
                        "Only " + batch.available.stripTrailingZeros().toPlainString() + " in stock of batch "
                                + batch.batchNo);
            }
            // A receipt of a new-batch line brings its own cost; the batch cost becomes the weighted
            // average of what is left and what arrives (same batch bought again at another rate).
            BigDecimal unitCost = batch.cost;
            if (quantity.signum() > 0 && line.newBatch() != null) {
                unitCost = line.newBatch().costPrice();
                batch.cost = StockMath.weightedAverage(batch.available, batch.cost, quantity, unitCost)
                        .setScale(2, java.math.RoundingMode.HALF_UP);
            }
            if (quantity.signum() > 0) {
                balance.avgCost = StockMath.weightedAverage(balance.quantity, balance.avgCost, quantity, unitCost);
                if (type.isReceipt()) {
                    batch.received = batch.received.add(quantity);
                }
            }
            batch.available = after;
            balance.quantity = balance.quantity.add(quantity);
            balance.touched = true;
            touched.put(batch.id, batch);

            UUID movementId = UUID.randomUUID();
            jdbc.update("""
                            INSERT INTO stock_movements (id, tenant_id, organization_id, store_id, product_id, batch_id,
                                movement_type, quantity, unit_cost, value, batch_balance_after, product_balance_after,
                                reference_type, reference_id, reference_line_id, reference_no, reason, created_by)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    movementId, posting.tenantId(), posting.organizationId(), batch.storeId, batch.productId, batch.id,
                    type.name(), quantity, unitCost, StockMath.value(quantity, unitCost), after, balance.quantity,
                    posting.referenceType(), posting.referenceId(), line.referenceLineId(), posting.referenceNo(),
                    line.reason(), posting.userId());
            movements.add(new Movement(movementId, batch.storeId, batch.productId, batch.id, type, quantity, after,
                    balance.quantity));
        }

        for (BatchRow batch : touched.values()) {
            jdbc.update("""
                            UPDATE stock_batches SET quantity_available = ?, quantity_received = ?, cost_price = ?,
                                   updated_at = now(), updated_by = ?, version = version + 1
                            WHERE id = ?""",
                    batch.available, batch.received, batch.cost, posting.userId(), batch.id);
        }
        for (BalanceRow balance : balances.values()) {
            if (balance.touched) {
                jdbc.update("""
                                UPDATE stock_balances SET quantity = ?, avg_cost = ?, last_movement_at = now(),
                                       updated_at = now(), version = version + 1
                                WHERE id = ?""",
                        balance.quantity, balance.avgCost, balance.id);
            }
        }
        return movements;
    }

    // ------------------------------------------------------------------

    private Map<UUID, BatchRow> loadExisting(StockPosting posting) {
        Map<UUID, BatchRow> rows = new HashMap<>();
        for (Line line : posting.lines()) {
            if ((line.batchId() == null) == (line.newBatch() == null)) {
                throw new IllegalArgumentException("A stock line needs either a batch or a new batch");
            }
            if (line.batchId() == null || rows.containsKey(line.batchId())) {
                continue;
            }
            BatchRow row = jdbc.query("""
                            SELECT id, store_id, product_id, batch_no, expiry_date, mrp, cost_price, quantity_available,
                                   quantity_received
                            FROM stock_batches WHERE id = ? AND organization_id = ?""",
                    rs -> rs.next() ? BatchRow.of(rs) : null, line.batchId(), posting.organizationId());
            if (row == null || !row.storeId.equals(line.storeId())) {
                throw BusinessException.badRequest("INVALID_REFERENCE", "Batch not found in this store");
            }
            rows.put(row.id, row);
        }
        return rows;
    }

    private Map<StoreProduct, BalanceRow> lockBalances(StockPosting posting, Map<UUID, BatchRow> existing) {
        TreeSet<StoreProduct> keys = new TreeSet<>(Comparator.comparing((StoreProduct k) -> k.storeId.toString())
                .thenComparing(k -> k.productId.toString()));
        for (Line line : posting.lines()) {
            UUID productId = line.batchId() != null ? existing.get(line.batchId()).productId : line.newBatch().productId();
            keys.add(new StoreProduct(line.storeId(), productId));
        }
        Map<StoreProduct, BalanceRow> balances = new LinkedHashMap<>();
        for (StoreProduct key : keys) {
            jdbc.update("""
                            INSERT INTO stock_balances (tenant_id, organization_id, store_id, product_id)
                            VALUES (?, ?, ?, ?) ON CONFLICT (store_id, product_id) DO NOTHING""",
                    posting.tenantId(), posting.organizationId(), key.storeId, key.productId);
            BalanceRow row = jdbc.queryForObject("""
                            SELECT id, quantity, avg_cost FROM stock_balances
                            WHERE store_id = ? AND product_id = ? FOR UPDATE""",
                    (rs, i) -> new BalanceRow(rs.getObject("id", UUID.class), rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("avg_cost")),
                    key.storeId, key.productId);
            balances.put(key, row);
        }
        return balances;
    }

    /** Locks the existing batches in id order and refreshes their quantities. */
    private void lockBatches(Map<UUID, BatchRow> existing) {
        Set<UUID> ids = new TreeSet<>(Comparator.comparing(UUID::toString));
        ids.addAll(existing.keySet());
        for (UUID id : ids) {
            BatchRow locked = jdbc.queryForObject("""
                            SELECT id, store_id, product_id, batch_no, expiry_date, mrp, cost_price, quantity_available,
                                   quantity_received
                            FROM stock_batches WHERE id = ? FOR UPDATE""",
                    (rs, i) -> BatchRow.of(rs), id);
            existing.put(id, locked);
        }
    }

    /** The row already in use in this posting, so repeated lines of one batch add up. */
    private static BatchRow known(Map<UUID, BatchRow> rows, BatchRow row) {
        return rows.computeIfAbsent(row.id, id -> row);
    }

    private BatchRow findOrCreate(StockPosting posting, UUID storeId, NewBatch spec, MovementType type) {
        String batchNo = spec.batchNo().trim();
        BatchRow row = jdbc.query("""
                        SELECT id, store_id, product_id, batch_no, expiry_date, mrp, cost_price, quantity_available,
                               quantity_received
                        FROM stock_batches WHERE store_id = ? AND product_id = ? AND upper(batch_no) = ? FOR UPDATE""",
                rs -> rs.next() ? BatchRow.of(rs) : null, storeId, spec.productId(), batchNo.toUpperCase(Locale.ROOT));
        if (row != null) {
            if (!row.expiry.equals(spec.expiryDate()) || row.mrp.compareTo(spec.mrp()) != 0) {
                throw BusinessException.conflict("BATCH_MISMATCH", "Batch " + row.batchNo
                        + " already exists with expiry " + row.expiry + " and MRP " + row.mrp);
            }
            return row;
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO stock_batches (id, tenant_id, organization_id, store_id, product_id, batch_no, mfg_date,
                            expiry_date, mrp, cost_price, selling_price, supplier_id, source_type, source_document_id,
                            created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, posting.tenantId(), posting.organizationId(), storeId, spec.productId(), batchNo,
                spec.mfgDate() == null ? null : Date.valueOf(spec.mfgDate()), Date.valueOf(spec.expiryDate()),
                spec.mrp(), spec.costPrice(), spec.sellingPrice(), spec.supplierId(), type.name(),
                posting.referenceId(), posting.userId(), posting.userId());
        return new BatchRow(id, storeId, spec.productId(), batchNo, spec.expiryDate(), spec.mrp(), spec.costPrice(),
                BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private record StoreProduct(UUID storeId, UUID productId) {
    }

    private static final class BalanceRow {
        final UUID id;
        BigDecimal quantity;
        BigDecimal avgCost;
        boolean touched;

        BalanceRow(UUID id, BigDecimal quantity, BigDecimal avgCost) {
            this.id = id;
            this.quantity = quantity;
            this.avgCost = avgCost;
        }
    }

    private static final class BatchRow {
        final UUID id;
        final UUID storeId;
        final UUID productId;
        final String batchNo;
        final LocalDate expiry;
        final BigDecimal mrp;
        BigDecimal cost;
        BigDecimal available;
        BigDecimal received;

        BatchRow(UUID id, UUID storeId, UUID productId, String batchNo, LocalDate expiry, BigDecimal mrp,
                 BigDecimal cost, BigDecimal available, BigDecimal received) {
            this.id = id;
            this.storeId = storeId;
            this.productId = productId;
            this.batchNo = batchNo;
            this.expiry = expiry;
            this.mrp = mrp;
            this.cost = cost;
            this.available = available;
            this.received = received;
        }

        static BatchRow of(java.sql.ResultSet rs) throws java.sql.SQLException {
            return new BatchRow(rs.getObject("id", UUID.class), rs.getObject("store_id", UUID.class),
                    rs.getObject("product_id", UUID.class), rs.getString("batch_no"),
                    rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("mrp"),
                    rs.getBigDecimal("cost_price"), rs.getBigDecimal("quantity_available"),
                    rs.getBigDecimal("quantity_received"));
        }
    }
}
