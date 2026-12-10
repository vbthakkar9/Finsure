package com.finsure.pharmacy.sales;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.Barcodes;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.sales.dto.SalesDtos.CustomerAccount;
import com.finsure.pharmacy.sales.dto.SalesDtos.PosProduct;
import com.finsure.pharmacy.sales.dto.SalesDtos.SaleBatch;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * What the counter needs while billing: product search with saleable stock, the FEFO batch split
 * for a quantity, and the saleable batches of a product. Saleable = not expired, with stock, in
 * the header store.
 */
@Service
@RequiredArgsConstructor
public class SalesQueryService {

    private final SalesSupport support;
    private final NamedParameterJdbcTemplate jdbc;

    private AuthorizedContext counter() {
        return support.inventory().requireStoreHeader(SalesSupport.CREATE);
    }

    @Transactional(readOnly = true)
    public List<PosProduct> products(String query, int size) {
        AuthorizedContext ctx = counter();
        LocalDate today = support.inventory().today(ctx);
        String barcode = Barcodes.normalize(text(query));
        boolean chargesGst = SalesSupport.chargesGst(support.storeGstScheme(ctx));
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId()).addValue("storeId", ctx.storeId()).addValue("today", today)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR).addValue("barcode", barcode, Types.VARCHAR)
                .addValue("limit", Math.min(Math.max(size, 1), 50));
        return jdbc.query("""
                        SELECT p.id, p.code, p.name, p.strength, p.generic_name, m.name AS manufacturer_name,
                               pu.code AS pack_unit, p.units_per_pack, p.mrp,
                               coalesce(sps.selling_price, p.selling_price) AS price,
                               CASE WHEN t.tax_type = 'TAXABLE' THEN t.gst_rate ELSE 0 END AS gst_rate, p.schedule,
                               p.prescription_required, coalesce(sps.is_active, TRUE) AS sellable,
                               (SELECT pb.barcode FROM product_barcodes pb WHERE pb.product_id = p.id AND pb.is_primary) AS barcode,
                               coalesce(x.stock, 0) AS stock, x.nearest_expiry,
                               EXISTS (SELECT 1 FROM product_barcodes pb WHERE pb.product_id = p.id
                                       AND pb.barcode = CAST(:barcode AS varchar)) AS barcode_match
                        FROM products p
                        JOIN units pu ON pu.id = p.pack_unit_id
                        JOIN tax_categories t ON t.id = p.tax_category_id
                        LEFT JOIN manufacturers m ON m.id = p.manufacturer_id
                        LEFT JOIN store_product_settings sps ON sps.product_id = p.id AND sps.store_id = :storeId
                        LEFT JOIN LATERAL (
                            SELECT sum(b.quantity_available) AS stock, min(b.expiry_date) AS nearest_expiry
                            FROM stock_batches b WHERE b.store_id = :storeId AND b.product_id = p.id
                              AND b.quantity_available > 0 AND b.expiry_date >= :today
                        ) x ON TRUE
                        WHERE p.organization_id = :orgId AND p.status = 'ACTIVE'
                          AND (CAST(:q AS varchar) IS NULL OR lower(p.name) LIKE CAST(:q AS varchar)
                               OR lower(p.code) LIKE CAST(:q AS varchar)
                               OR lower(coalesce(p.generic_name, '')) LIKE CAST(:q AS varchar)
                               OR EXISTS (SELECT 1 FROM product_barcodes pb WHERE pb.product_id = p.id
                                          AND pb.barcode = CAST(:barcode AS varchar)))
                        ORDER BY barcode_match DESC, (coalesce(x.stock, 0) > 0) DESC, lower(p.name), p.strength
                        LIMIT :limit""",
                params, (rs, i) -> {
                    BigDecimal price = rs.getBigDecimal("price");
                    BigDecimal mrp = rs.getBigDecimal("mrp");
                    return new PosProduct(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                            rs.getString("strength"), rs.getString("generic_name"), rs.getString("manufacturer_name"),
                            rs.getString("pack_unit"), rs.getInt("units_per_pack"), mrp, price.min(mrp),
                            chargesGst ? rs.getBigDecimal("gst_rate") : BigDecimal.ZERO, rs.getString("schedule"),
                            rs.getBoolean("prescription_required"), rs.getBigDecimal("stock"),
                            rs.getObject("nearest_expiry", LocalDate.class), rs.getString("barcode"),
                            rs.getBoolean("sellable"));
                });
    }

    /** Saleable batches of a product, first to expire first. */
    @Transactional(readOnly = true)
    public List<SaleBatch> batches(UUID productId) {
        AuthorizedContext ctx = counter();
        return saleable(ctx, productId);
    }

    /** The FEFO split of a quantity over the saleable batches (INSUFFICIENT_STOCK when short). */
    @Transactional(readOnly = true)
    public List<SaleBatch> allocate(UUID productId, BigDecimal quantity) {
        AuthorizedContext ctx = counter();
        if (quantity == null || quantity.signum() <= 0) {
            throw BusinessException.badRequest("QUANTITY_REQUIRED", "quantity", "Enter a quantity");
        }
        List<SaleBatch> out = new ArrayList<>();
        BigDecimal left = quantity;
        for (SaleBatch b : saleable(ctx, productId)) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal take = left.min(b.available());
            out.add(new SaleBatch(b.batchId(), b.batchNo(), b.expiryDate(), b.mrp(), b.price(), b.available(), take,
                    b.fefoFirst()));
            left = left.subtract(take);
        }
        if (left.signum() > 0) {
            BigDecimal have = quantity.subtract(left);
            throw new BusinessException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
                    "Only " + have.stripTrailingZeros().toPlainString() + " in stock");
        }
        return out;
    }

    List<SaleBatch> saleable(AuthorizedContext ctx, UUID productId) {
        LocalDate today = support.inventory().today(ctx);
        Integer known = jdbc.queryForObject("SELECT count(*) FROM products WHERE id = :id AND organization_id = :orgId",
                Map.of("id", productId, "orgId", ctx.organizationId()), Integer.class);
        if (known == null || known == 0) {
            throw BusinessException.notFound("Product");
        }
        List<SaleBatch> rows = jdbc.query("""
                        SELECT b.id, b.batch_no, b.expiry_date, b.mrp, b.selling_price, b.quantity_available
                        FROM stock_batches b
                        WHERE b.store_id = :storeId AND b.product_id = :productId AND b.quantity_available > 0
                          AND b.expiry_date >= :today
                        ORDER BY b.expiry_date, b.batch_no""",
                new MapSqlParameterSource().addValue("storeId", ctx.storeId()).addValue("productId", productId)
                        .addValue("today", today),
                (rs, i) -> new SaleBatch(rs.getObject("id", UUID.class), rs.getString("batch_no"),
                        rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("mrp"),
                        rs.getBigDecimal("selling_price").min(rs.getBigDecimal("mrp")),
                        rs.getBigDecimal("quantity_available"), null, i == 0));
        return rows;
    }

    /** The store's billing settings the counter needs (without CONFIG_VIEW). */
    @Transactional(readOnly = true)
    public com.finsure.pharmacy.sales.dto.SalesDtos.CounterSettings settings() {
        AuthorizedContext ctx = counter();
        return new com.finsure.pharmacy.sales.dto.SalesDtos.CounterSettings(
                support.config(ctx, "billing.pricing_mode"), support.config(ctx, "billing.round_off_rule"),
                new BigDecimal(support.config(ctx, "billing.max_discount_percent")),
                List.copyOf(support.paymentMethods(ctx)),
                Boolean.parseBoolean(support.config(ctx, "billing.credit_sales_enabled")),
                support.config(ctx, "inventory.batch_selection"), support.config(ctx, "billing.print_format"),
                support.inventory().can(ctx, SalesSupport.DISCOUNT_OVERRIDE),
                support.inventory().can(ctx, SalesSupport.BATCH_OVERRIDE),
                support.inventory().can(ctx, SalesSupport.CREDIT));
    }

    /** The customer's balance and remaining credit, for the counter. */
    @Transactional(readOnly = true)
    public CustomerAccount account(UUID customerId) {
        AuthorizedContext ctx = support.inventory().requireStoreHeader(SalesSupport.CREATE);
        SalesSupport.CustomerRow c = support.customer(ctx, customerId, false);
        BigDecimal balance = support.balance(c);
        BigDecimal available = c.creditLimit().subtract(balance);
        return new CustomerAccount(c.id(), c.name(), c.mobile(), c.creditLimit(), balance,
                available.signum() < 0 ? BigDecimal.ZERO : available);
    }
}
