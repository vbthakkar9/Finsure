package com.finsure.pharmacy.inventory.document;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.PageResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.inventory.InventorySupport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.Actions;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.CountEntry;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.CountEntryRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentListItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.LineDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.LineRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.RejectRequest;
import com.finsure.pharmacy.inventory.stock.MovementType;
import com.finsure.pharmacy.inventory.stock.StockLedgerService;
import com.finsure.pharmacy.inventory.stock.StockMath;
import com.finsure.pharmacy.inventory.stock.StockPosting;
import com.finsure.pharmacy.inventory.stock.StockPosting.Line;
import com.finsure.pharmacy.inventory.stock.StockPosting.NewBatch;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * Inventory documents: opening stock, adjustments, write-offs, stock counts and store transfers.
 *
 * <p>Life cycle: DRAFT → (PENDING_APPROVAL →) POSTED, or REJECTED / CANCELLED. Adjustments,
 * write-offs and counts wait for approval when {@code inventory.adjustment_requires_approval} is
 * on at the store; opening stock and transfers post when submitted. Posting goes through
 * {@link StockLedgerService}; the document row is locked first, so a document posts only once.
 */
@Service
@RequiredArgsConstructor
public class InventoryDocumentService {

    static final String REFERENCE_TYPE = "INVENTORY_DOCUMENT";
    private static final Set<String> APPROVAL_TYPES = Set.of("ADJUSTMENT", "WRITE_OFF", "COUNT");

    private final InventorySupport support;
    private final StockLedgerService ledger;
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    static String permissionFor(String docType) {
        return switch (docType) {
            case "OPENING" -> InventorySupport.OPENING;
            case "TRANSFER" -> InventorySupport.TRANSFER;
            default -> InventorySupport.ADJUST;
        };
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public PageResponse<DocumentListItem> list(String docType, String status, String query, UUID storeId,
                                               int page, int size) {
        AuthorizedContext header = support.headerContext();
        Set<UUID> stores = support.storesWith(header, InventorySupport.VIEW, storeId);
        int safeSize = MasterDataSupport.safeSize(size);
        int safePage = MasterDataSupport.safePage(page);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", header.organizationId())
                .addValue("stores", stores)
                .addValue("type", text(docType), Types.VARCHAR)
                .addValue("status", text(status), Types.VARCHAR)
                .addValue("q", MasterDataSupport.like(query), Types.VARCHAR)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        String from = """
                 FROM inventory_documents d
                 JOIN stores s ON s.id = d.store_id
                 LEFT JOIN stores ts ON ts.id = d.target_store_id
                 LEFT JOIN user_profiles up ON up.user_id = d.created_by
                WHERE d.organization_id = :orgId
                  AND (d.store_id IN (:stores) OR d.target_store_id IN (:stores))
                  AND (CAST(:type AS varchar) IS NULL OR d.doc_type = CAST(:type AS varchar))
                  AND (CAST(:status AS varchar) IS NULL OR d.status = CAST(:status AS varchar))
                  AND (CAST(:q AS varchar) IS NULL OR lower(d.doc_no) LIKE CAST(:q AS varchar)
                       OR lower(coalesce(d.reason, '')) LIKE CAST(:q AS varchar))
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + from, params, Long.class);
        List<DocumentListItem> items = jdbc.query("""
                        SELECT d.id, d.doc_type, d.doc_no, d.doc_date, d.status, d.store_id, s.name AS store_name,
                               d.target_store_id, ts.name AS target_store_name, d.reason, up.full_name AS created_by_name,
                               d.created_at, d.posted_at,
                               (SELECT count(*) FROM inventory_document_lines l WHERE l.document_id = d.id) AS line_count
                        """ + from + " ORDER BY d.created_at DESC, d.doc_no DESC LIMIT :limit OFFSET :offset",
                params, (rs, i) -> new DocumentListItem(rs.getObject("id", UUID.class), rs.getString("doc_type"),
                        rs.getString("doc_no"), rs.getObject("doc_date", LocalDate.class), rs.getString("status"),
                        rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                        rs.getObject("target_store_id", UUID.class), rs.getString("target_store_name"),
                        rs.getInt("line_count"), rs.getString("reason"), rs.getString("created_by_name"),
                        instant(rs, "created_at"), instant(rs, "posted_at")));
        return MasterDataSupport.page(items, safePage, safeSize, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public DocumentDto get(UUID id) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, false);
        AuthorizedContext storeCtx = viewContext(header, doc);
        return toDto(header, doc, storeCtx);
    }

    // ------------------------------------------------------------------ drafts

    @Transactional
    public DocumentDto create(DocumentRequest request) {
        String type = request.docType();
        AuthorizedContext ctx = support.requireStoreHeader(permissionFor(type));
        LocalDate today = support.today(ctx);
        UUID target = "TRANSFER".equals(type) ? validateTarget(ctx, request.targetStoreId()) : null;
        UUID categoryId = "COUNT".equals(type) ? validateCategory(ctx, request.countCategoryId()) : null;
        List<LineRequest> lines = "COUNT".equals(type) ? List.of() : nullToEmpty(request.lines());
        List<ValidLine> valid = validateLines(ctx, type, lines, today);

        UUID id = UUID.randomUUID();
        String docNo = support.nextNumber(ctx, type, today);
        jdbc.update("""
                        INSERT INTO inventory_documents (id, tenant_id, organization_id, store_id, target_store_id, doc_type,
                            doc_no, doc_date, reason, remarks, count_category_id, created_by, updated_by)
                        VALUES (:id, :tenantId, :orgId, :storeId, :target, :type, :docNo, :docDate, :reason, :remarks,
                            :categoryId, :userId, :userId)""",
                new MapSqlParameterSource()
                        .addValue("id", id).addValue("tenantId", ctx.tenantId()).addValue("orgId", ctx.organizationId())
                        .addValue("storeId", ctx.storeId()).addValue("target", target, Types.OTHER)
                        .addValue("type", type).addValue("docNo", docNo).addValue("docDate", today)
                        .addValue("reason", text(request.reason()), Types.VARCHAR)
                        .addValue("remarks", text(request.remarks()), Types.VARCHAR)
                        .addValue("categoryId", categoryId, Types.OTHER)
                        .addValue("userId", ctx.userId()));
        if ("COUNT".equals(type)) {
            int count = createCountLines(ctx, id, categoryId);
            if (count == 0) {
                throw BusinessException.badRequest("NOTHING_TO_COUNT", "There is no stock to count in this store");
            }
        } else {
            insertLines(ctx, id, valid);
        }
        Header doc = load(ctx, id, false);
        DocumentDto dto = toDto(ctx, doc, ctx);
        audit(ctx, doc, "INVENTORY_DOCUMENT_CREATED", null, Map.of("lines", dto.lines().size()));
        return dto;
    }

    @Transactional
    public DocumentDto update(UUID id, DocumentRequest request) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        AuthorizedContext ctx = support.requireAtStore(header, doc.storeId, permissionFor(doc.docType));
        requireStatus(doc, "DRAFT");
        checkVersion(doc, request.version());
        if (!doc.docType.equals(request.docType())) {
            throw BusinessException.badRequest("INVALID_REQUEST", "docType", "The document type can't be changed");
        }
        LocalDate today = support.today(ctx);
        UUID target = "TRANSFER".equals(doc.docType) ? validateTarget(ctx, request.targetStoreId()) : null;
        if (!"COUNT".equals(doc.docType)) {
            List<ValidLine> valid = validateLines(ctx, doc.docType, nullToEmpty(request.lines()), today);
            jdbc.update("DELETE FROM inventory_document_lines WHERE document_id = :id", Map.of("id", id));
            insertLines(ctx, id, valid);
        }
        jdbc.update("""
                        UPDATE inventory_documents SET reason = :reason, remarks = :remarks, target_store_id = :target,
                               updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                new MapSqlParameterSource().addValue("id", id)
                        .addValue("reason", text(request.reason()), Types.VARCHAR)
                        .addValue("remarks", text(request.remarks()), Types.VARCHAR)
                        .addValue("target", target, Types.OTHER).addValue("userId", ctx.userId()));
        audit(ctx, doc, "INVENTORY_DOCUMENT_UPDATED", null, null);
        return toDto(header, load(header, id, false), ctx);
    }

    /** Enters counted quantities on a draft stock count (null clears a count). */
    @Transactional
    public DocumentDto saveCounts(UUID id, CountEntryRequest request) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        if (!"COUNT".equals(doc.docType)) {
            throw BusinessException.badRequest("INVALID_REQUEST", "Only stock counts have counted quantities");
        }
        AuthorizedContext ctx = support.requireAtStore(header, doc.storeId, InventorySupport.ADJUST);
        requireStatus(doc, "DRAFT");
        checkVersion(doc, request.version());
        Map<UUID, Boolean> looseByLine = new HashMap<>();
        jdbc.query("""
                        SELECT l.id, p.allow_loose_sale FROM inventory_document_lines l
                        JOIN products p ON p.id = l.product_id WHERE l.document_id = :id""",
                Map.of("id", id), rs -> {
                    looseByLine.put(rs.getObject("id", UUID.class), rs.getBoolean("allow_loose_sale"));
                });
        for (int i = 0; i < request.lines().size(); i++) {
            CountEntry entry = request.lines().get(i);
            Boolean loose = looseByLine.get(entry.lineId());
            if (loose == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", "Line not found in this count");
            }
            BigDecimal counted = entry.countedQuantity();
            if (counted != null && !loose && !StockMath.isWhole(counted)) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", "lines." + i + ".countedQuantity",
                        "This product is counted in whole packs");
            }
            jdbc.update("UPDATE inventory_document_lines SET counted_quantity = :counted WHERE id = :lineId",
                    new MapSqlParameterSource().addValue("counted", counted, Types.NUMERIC)
                            .addValue("lineId", entry.lineId()));
        }
        touch(id, ctx);
        return toDto(header, load(header, id, false), ctx);
    }

    // ------------------------------------------------------------------ actions

    @Transactional
    public DocumentDto submit(UUID id, Long version) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        AuthorizedContext ctx = support.requireAtStore(header, doc.storeId, permissionFor(doc.docType));
        requireStatus(doc, "DRAFT");
        checkVersion(doc, version);
        int lines = countLines(id, "COUNT".equals(doc.docType));
        if (lines == 0) {
            throw "COUNT".equals(doc.docType)
                    ? BusinessException.badRequest("NOTHING_COUNTED", "Enter at least one counted quantity")
                    : BusinessException.badRequest("NO_LINES", "Add at least one line");
        }
        jdbc.update("""
                        UPDATE inventory_documents SET submitted_by = :userId, submitted_at = now(), updated_at = now(),
                               updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        if (needsApproval(ctx, doc.docType)) {
            setStatus(id, "PENDING_APPROVAL");
            audit(ctx, doc, "INVENTORY_DOCUMENT_SUBMITTED", null, Map.of("status", "PENDING_APPROVAL"));
        } else {
            post(ctx, doc);
        }
        return toDto(header, load(header, id, false), ctx);
    }

    @Transactional
    public DocumentDto approve(UUID id, Long version) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        AuthorizedContext ctx = support.requireAtStore(header, doc.storeId, InventorySupport.APPROVE);
        requireStatus(doc, "PENDING_APPROVAL");
        checkVersion(doc, version);
        if (isOwnDocument(doc, ctx.userId()) && !support.configBoolean(ctx, "inventory.allow_self_approval")) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SELF_APPROVAL_NOT_ALLOWED",
                    "Another user must approve your own stock change");
        }
        jdbc.update("""
                        UPDATE inventory_documents SET approved_by = :userId, approved_at = now(), updated_at = now(),
                               updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        audit(ctx, doc, "INVENTORY_DOCUMENT_APPROVED", null, null);
        post(ctx, doc);
        return toDto(header, load(header, id, false), ctx);
    }

    @Transactional
    public DocumentDto reject(UUID id, RejectRequest request) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        AuthorizedContext ctx = support.requireAtStore(header, doc.storeId, InventorySupport.APPROVE);
        requireStatus(doc, "PENDING_APPROVAL");
        checkVersion(doc, request.version());
        jdbc.update("""
                        UPDATE inventory_documents SET status = 'REJECTED', rejected_by = :userId, rejected_at = now(),
                               rejection_reason = :reason, updated_at = now(), updated_by = :userId,
                               version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId(), "reason", request.reason().trim()));
        audit(ctx, doc, "INVENTORY_DOCUMENT_REJECTED", null, Map.of("reason", request.reason().trim()));
        return toDto(header, load(header, id, false), ctx);
    }

    @Transactional
    public DocumentDto cancel(UUID id, Long version) {
        AuthorizedContext header = support.headerContext();
        Header doc = load(header, id, true);
        AuthorizedContext ctx = support.storeContext(header, doc.storeId);
        if (!support.can(ctx, permissionFor(doc.docType)) && !support.can(ctx, InventorySupport.APPROVE)) {
            support.requireAtStore(header, doc.storeId, permissionFor(doc.docType));
        }
        if (!"DRAFT".equals(doc.status) && !"PENDING_APPROVAL".equals(doc.status)) {
            throw invalidStatus(doc);
        }
        checkVersion(doc, version);
        jdbc.update("""
                        UPDATE inventory_documents SET status = 'CANCELLED', cancelled_by = :userId, cancelled_at = now(),
                               updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
        audit(ctx, doc, "INVENTORY_DOCUMENT_CANCELLED", null, null);
        return toDto(header, load(header, id, false), ctx);
    }

    // ------------------------------------------------------------------ posting

    private void post(AuthorizedContext ctx, Header doc) {
        LocalDate today = support.today(ctx);
        List<Line> lines = new ArrayList<>();
        if ("TRANSFER".equals(doc.docType)) {
            requireActiveStore(ctx, doc.targetStoreId);
        }
        jdbc.query("""
                        SELECT l.id, l.product_id, l.batch_id, l.batch_no, l.mfg_date, l.expiry_date, l.mrp, l.cost_price,
                               l.selling_price, l.supplier_id, l.quantity, l.counted_quantity, l.reason_code, l.remarks,
                               b.batch_no AS b_batch_no, b.mfg_date AS b_mfg_date, b.expiry_date AS b_expiry_date,
                               b.mrp AS b_mrp, b.cost_price AS b_cost_price, b.selling_price AS b_selling_price,
                               b.supplier_id AS b_supplier_id
                        FROM inventory_document_lines l
                        LEFT JOIN stock_batches b ON b.id = l.batch_id
                        WHERE l.document_id = :id ORDER BY l.line_no""",
                Map.of("id", doc.id), rs -> {
                    UUID lineId = rs.getObject("id", UUID.class);
                    UUID batchId = rs.getObject("batch_id", UUID.class);
                    BigDecimal qty = rs.getBigDecimal("quantity");
                    String reason = movementReason(rs.getString("reason_code"), rs.getString("remarks"), doc.reason);
                    switch (doc.docType) {
                        case "OPENING" -> lines.add(Line.receive(doc.storeId, new NewBatch(
                                rs.getObject("product_id", UUID.class), rs.getString("batch_no"),
                                rs.getObject("mfg_date", LocalDate.class), rs.getObject("expiry_date", LocalDate.class),
                                rs.getBigDecimal("mrp"), rs.getBigDecimal("cost_price"),
                                rs.getBigDecimal("selling_price"), rs.getObject("supplier_id", UUID.class)),
                                qty, MovementType.OPENING, lineId, reason));
                        case "ADJUSTMENT" -> lines.add(Line.change(doc.storeId, batchId, qty,
                                qty.signum() > 0 ? MovementType.ADJUSTMENT_IN : MovementType.ADJUSTMENT_OUT,
                                lineId, reason));
                        case "WRITE_OFF" -> {
                            boolean expired = rs.getObject("b_expiry_date", LocalDate.class).isBefore(today);
                            lines.add(Line.change(doc.storeId, batchId, qty.negate(),
                                    expired ? MovementType.EXPIRY_WRITE_OFF : MovementType.DAMAGE_WRITE_OFF,
                                    lineId, reason));
                        }
                        case "COUNT" -> {
                            BigDecimal counted = rs.getBigDecimal("counted_quantity");
                            if (counted != null) {
                                lines.add(Line.count(doc.storeId, batchId, counted, lineId, reason));
                            }
                        }
                        case "TRANSFER" -> {
                            LocalDate expiry = rs.getObject("b_expiry_date", LocalDate.class);
                            if (expiry.isBefore(today)) {
                                throw BusinessException.badRequest("BATCH_EXPIRED",
                                        "Batch " + rs.getString("b_batch_no") + " has expired and can't be transferred");
                            }
                            lines.add(Line.change(doc.storeId, batchId, qty.negate(), MovementType.TRANSFER_OUT,
                                    lineId, reason));
                            lines.add(Line.receive(doc.targetStoreId, new NewBatch(
                                    rs.getObject("product_id", UUID.class), rs.getString("b_batch_no"),
                                    rs.getObject("b_mfg_date", LocalDate.class), expiry, rs.getBigDecimal("b_mrp"),
                                    rs.getBigDecimal("b_cost_price"), rs.getBigDecimal("b_selling_price"),
                                    rs.getObject("b_supplier_id", UUID.class)),
                                    qty, MovementType.TRANSFER_IN, lineId, reason));
                        }
                        default -> throw new IllegalStateException(doc.docType);
                    }
                });
        var movements = ledger.post(new StockPosting(ctx.tenantId(), ctx.organizationId(), ctx.userId(),
                REFERENCE_TYPE, doc.id, doc.docNo, today, lines));
        jdbc.update("""
                        UPDATE inventory_documents SET status = 'POSTED', posted_by = :userId, posted_at = now(),
                               updated_at = now(), updated_by = :userId, version = version + 1 WHERE id = :id""",
                Map.of("id", doc.id, "userId", ctx.userId()));
        audit(ctx, doc, "INVENTORY_DOCUMENT_POSTED", null, Map.of("movements", movements.size()));
    }

    private static String movementReason(String code, String remarks, String docReason) {
        String text = StringUtils.hasText(remarks) ? remarks.trim() : docReason;
        if (code == null) {
            return text;
        }
        return text == null ? code : code + ": " + text;
    }

    private boolean needsApproval(AuthorizedContext ctx, String docType) {
        return APPROVAL_TYPES.contains(docType) && support.configBoolean(ctx, "inventory.adjustment_requires_approval");
    }

    private static boolean isOwnDocument(Header doc, UUID userId) {
        return userId.equals(doc.createdBy) || userId.equals(doc.submittedBy);
    }

    // ------------------------------------------------------------------ validation

    private record ValidLine(UUID productId, UUID batchId, String batchNo, LocalDate mfgDate, LocalDate expiryDate,
                             BigDecimal mrp, BigDecimal costPrice, BigDecimal sellingPrice, UUID supplierId,
                             BigDecimal quantity, String reasonCode, String remarks) {
    }

    private List<ValidLine> validateLines(AuthorizedContext ctx, String type, List<LineRequest> lines, LocalDate today) {
        List<ValidLine> valid = new ArrayList<>();
        Map<UUID, BigDecimal> outByBatch = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            LineRequest l = lines.get(i);
            String f = "lines." + i + ".";
            Map<String, Object> product = jdbc.query("""
                            SELECT status, allow_loose_sale FROM products WHERE id = :id AND organization_id = :orgId""",
                    Map.of("id", l.productId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? Map.of("status", rs.getString("status"), "loose", rs.getBoolean("allow_loose_sale"))
                            : null);
            if (product == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "productId", "Product not found");
            }
            BigDecimal qty = l.quantity();
            if (qty == null || qty.signum() == 0) {
                throw BusinessException.badRequest("QUANTITY_REQUIRED", f + "quantity", "Enter a quantity");
            }
            if (!"ADJUSTMENT".equals(type) && qty.signum() < 0) {
                throw BusinessException.badRequest("INVALID_QUANTITY", f + "quantity", "The quantity must be positive");
            }
            if (!(Boolean) product.get("loose") && !StockMath.isWhole(qty)) {
                throw BusinessException.badRequest("QUANTITY_NOT_WHOLE", f + "quantity",
                        "This product is stocked in whole packs");
            }
            String reasonCode = text(l.reasonCode());
            if (("ADJUSTMENT".equals(type) || "WRITE_OFF".equals(type)) && reasonCode == null) {
                throw BusinessException.badRequest("REASON_REQUIRED", f + "reasonCode", "Choose a reason");
            }

            if ("OPENING".equals(type)) {
                MasterDataSupport.requireActive((String) product.get("status"), "Product");
                valid.add(validateNewBatch(ctx, l, f, today, qty, reasonCode));
                continue;
            }
            if (l.batchId() == null) {
                throw BusinessException.badRequest("BATCH_REQUIRED", f + "batchId", "Choose a batch");
            }
            Map<String, Object> batch = jdbc.query("""
                            SELECT store_id, product_id, batch_no, expiry_date, quantity_available
                            FROM stock_batches WHERE id = :id AND organization_id = :orgId""",
                    Map.of("id", l.batchId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? Map.of("store", rs.getObject("store_id", UUID.class),
                            "product", rs.getObject("product_id", UUID.class), "batchNo", rs.getString("batch_no"),
                            "expiry", rs.getObject("expiry_date", LocalDate.class),
                            "available", rs.getBigDecimal("quantity_available")) : null);
            if (batch == null || !ctx.storeId().equals(batch.get("store")) || !l.productId().equals(batch.get("product"))) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "batchId", "Batch not found for this product");
            }
            if ("TRANSFER".equals(type) && ((LocalDate) batch.get("expiry")).isBefore(today)) {
                throw BusinessException.badRequest("BATCH_EXPIRED", f + "batchId",
                        "Batch " + batch.get("batchNo") + " has expired and can't be transferred");
            }
            BigDecimal out = "ADJUSTMENT".equals(type) ? (qty.signum() < 0 ? qty.negate() : BigDecimal.ZERO) : qty;
            BigDecimal totalOut = outByBatch.merge(l.batchId(), out, BigDecimal::add);
            BigDecimal available = (BigDecimal) batch.get("available");
            if (totalOut.compareTo(available) > 0) {
                throw new BusinessException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
                        "Only " + available.stripTrailingZeros().toPlainString() + " in stock of batch "
                                + batch.get("batchNo"),
                        List.of(new com.finsure.common.api.ApiError.FieldError(f + "quantity",
                                "Only " + available.stripTrailingZeros().toPlainString() + " in stock")));
            }
            valid.add(new ValidLine(l.productId(), l.batchId(), null, null, null, null, null, null, null, qty,
                    reasonCode, text(l.remarks())));
        }
        return valid;
    }

    private ValidLine validateNewBatch(AuthorizedContext ctx, LineRequest l, String f, LocalDate today,
                                       BigDecimal qty, String reasonCode) {
        if (l.batchId() != null) {
            throw BusinessException.badRequest("INVALID_REQUEST", f + "batchId",
                    "Opening stock creates new batches");
        }
        String batchNo = text(l.batchNo());
        if (batchNo == null) {
            throw BusinessException.badRequest("BATCH_NO_REQUIRED", f + "batchNo", "Enter the batch number");
        }
        if (l.expiryDate() == null) {
            throw BusinessException.badRequest("EXPIRY_REQUIRED", f + "expiryDate", "Enter the expiry date");
        }
        if (l.expiryDate().isBefore(today)) {
            throw BusinessException.badRequest("BATCH_EXPIRED", f + "expiryDate", "This batch has already expired");
        }
        if (l.mfgDate() != null && (l.mfgDate().isAfter(today) || l.mfgDate().isAfter(l.expiryDate()))) {
            throw BusinessException.badRequest("INVALID_DATE", f + "mfgDate",
                    "The manufacturing date must be before today and the expiry date");
        }
        if (l.mrp() == null || l.mrp().signum() <= 0) {
            throw BusinessException.badRequest("MRP_REQUIRED", f + "mrp", "Enter the MRP");
        }
        if (l.costPrice() == null) {
            throw BusinessException.badRequest("COST_REQUIRED", f + "costPrice", "Enter the cost per pack");
        }
        if (l.sellingPrice() == null) {
            throw BusinessException.badRequest("PRICE_REQUIRED", f + "sellingPrice", "Enter the selling price");
        }
        if (l.sellingPrice().compareTo(l.mrp()) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", f + "sellingPrice", "The selling price can't exceed the MRP");
        }
        if (l.costPrice().compareTo(l.mrp()) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", f + "costPrice", "The cost can't exceed the MRP");
        }
        if (l.supplierId() != null) {
            String status = jdbc.query("SELECT status FROM suppliers WHERE id = :id AND organization_id = :orgId",
                    Map.of("id", l.supplierId(), "orgId", ctx.organizationId()),
                    rs -> rs.next() ? rs.getString("status") : null);
            if (status == null) {
                throw BusinessException.badRequest("INVALID_REFERENCE", f + "supplierId", "Supplier not found");
            }
            MasterDataSupport.requireActive(status, "Supplier");
        }
        return new ValidLine(l.productId(), null, batchNo, l.mfgDate(), l.expiryDate(), l.mrp(), l.costPrice(),
                l.sellingPrice(), l.supplierId(), qty, reasonCode, text(l.remarks()));
    }

    private UUID validateTarget(AuthorizedContext ctx, UUID target) {
        if (target == null) {
            throw BusinessException.badRequest("TARGET_REQUIRED", "targetStoreId", "Choose the store to transfer to");
        }
        if (target.equals(ctx.storeId())) {
            throw BusinessException.badRequest("SAME_STORE", "targetStoreId", "Choose a different store");
        }
        requireActiveStore(ctx, target);
        return target;
    }

    private void requireActiveStore(AuthorizedContext ctx, UUID storeId) {
        String status = jdbc.query("SELECT status FROM stores WHERE id = :id AND organization_id = :orgId",
                Map.of("id", storeId, "orgId", ctx.organizationId()), rs -> rs.next() ? rs.getString("status") : null);
        if (status == null) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "targetStoreId", "Store not found");
        }
        if (!"ACTIVE".equals(status)) {
            throw BusinessException.badRequest("INACTIVE_REFERENCE", "targetStoreId", "The store is inactive");
        }
    }

    private UUID validateCategory(AuthorizedContext ctx, UUID categoryId) {
        if (categoryId == null) {
            return null;
        }
        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM product_categories WHERE id = :id AND organization_id = :orgId",
                Map.of("id", categoryId, "orgId", ctx.organizationId()), Integer.class);
        if (found == null || found == 0) {
            throw BusinessException.badRequest("INVALID_REFERENCE", "countCategoryId", "Category not found");
        }
        return categoryId;
    }

    // ------------------------------------------------------------------ persistence helpers

    private void insertLines(AuthorizedContext ctx, UUID docId, List<ValidLine> lines) {
        int no = 1;
        for (ValidLine l : lines) {
            jdbc.update("""
                            INSERT INTO inventory_document_lines (document_id, organization_id, line_no, product_id, batch_id,
                                batch_no, mfg_date, expiry_date, mrp, cost_price, selling_price, supplier_id, quantity,
                                reason_code, remarks)
                            VALUES (:docId, :orgId, :no, :productId, :batchId, :batchNo, :mfg, :expiry, :mrp, :cost,
                                :selling, :supplierId, :qty, :reason, :remarks)""",
                    new MapSqlParameterSource().addValue("docId", docId).addValue("orgId", ctx.organizationId())
                            .addValue("no", no++).addValue("productId", l.productId())
                            .addValue("batchId", l.batchId(), Types.OTHER)
                            .addValue("batchNo", l.batchNo(), Types.VARCHAR)
                            .addValue("mfg", l.mfgDate(), Types.DATE).addValue("expiry", l.expiryDate(), Types.DATE)
                            .addValue("mrp", l.mrp(), Types.NUMERIC).addValue("cost", l.costPrice(), Types.NUMERIC)
                            .addValue("selling", l.sellingPrice(), Types.NUMERIC)
                            .addValue("supplierId", l.supplierId(), Types.OTHER)
                            .addValue("qty", l.quantity(), Types.NUMERIC)
                            .addValue("reason", l.reasonCode(), Types.VARCHAR)
                            .addValue("remarks", l.remarks(), Types.VARCHAR));
        }
    }

    /** Snapshots every batch with stock in the store (optionally one category and its sub-categories). */
    private int createCountLines(AuthorizedContext ctx, UUID docId, UUID categoryId) {
        return jdbc.update("""
                        INSERT INTO inventory_document_lines (document_id, organization_id, line_no, product_id, batch_id,
                            system_quantity)
                        SELECT :docId, :orgId, row_number() OVER (ORDER BY lower(p.name), p.code, b.expiry_date, b.batch_no),
                               b.product_id, b.id, b.quantity_available
                        FROM stock_batches b
                        JOIN products p ON p.id = b.product_id
                        LEFT JOIN product_categories c ON c.id = p.category_id
                        WHERE b.store_id = :storeId AND b.quantity_available > 0
                          AND (CAST(:categoryId AS uuid) IS NULL OR p.category_id = CAST(:categoryId AS uuid)
                               OR c.parent_id = CAST(:categoryId AS uuid))""",
                new MapSqlParameterSource().addValue("docId", docId).addValue("orgId", ctx.organizationId())
                        .addValue("storeId", ctx.storeId()).addValue("categoryId", categoryId, Types.OTHER));
    }

    private int countLines(UUID docId, boolean countedOnly) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM inventory_document_lines WHERE document_id = :id"
                        + (countedOnly ? " AND counted_quantity IS NOT NULL" : ""),
                Map.of("id", docId), Integer.class);
        return n == null ? 0 : n;
    }

    private void setStatus(UUID id, String status) {
        jdbc.update("UPDATE inventory_documents SET status = :status WHERE id = :id",
                Map.of("id", id, "status", status));
    }

    private void touch(UUID id, AuthorizedContext ctx) {
        jdbc.update("""
                        UPDATE inventory_documents SET updated_at = now(), updated_by = :userId, version = version + 1
                        WHERE id = :id""",
                Map.of("id", id, "userId", ctx.userId()));
    }

    private static final class Header {
        UUID id;
        UUID storeId;
        UUID targetStoreId;
        String docType;
        String docNo;
        String status;
        String reason;
        UUID createdBy;
        UUID submittedBy;
        long version;
    }

    /** The document of the header organization (404 for another organization's id). */
    private Header load(AuthorizedContext header, UUID id, boolean lock) {
        Header doc = jdbc.query("""
                        SELECT id, store_id, target_store_id, doc_type, doc_no, status, reason, created_by, submitted_by,
                               version
                        FROM inventory_documents WHERE id = :id AND organization_id = :orgId"""
                        + (lock ? " FOR UPDATE" : ""),
                Map.of("id", id, "orgId", header.organizationId()), rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    Header h = new Header();
                    h.id = rs.getObject("id", UUID.class);
                    h.storeId = rs.getObject("store_id", UUID.class);
                    h.targetStoreId = rs.getObject("target_store_id", UUID.class);
                    h.docType = rs.getString("doc_type");
                    h.docNo = rs.getString("doc_no");
                    h.status = rs.getString("status");
                    h.reason = rs.getString("reason");
                    h.createdBy = rs.getObject("created_by", UUID.class);
                    h.submittedBy = rs.getObject("submitted_by", UUID.class);
                    h.version = rs.getLong("version");
                    return h;
                });
        if (doc == null) {
            throw BusinessException.notFound("Inventory document");
        }
        return doc;
    }

    /** A context where the user may view the document: its store, or the receiving store of a transfer. */
    private AuthorizedContext viewContext(AuthorizedContext header, Header doc) {
        for (UUID storeId : doc.targetStoreId == null ? List.of(doc.storeId) : List.of(doc.storeId, doc.targetStoreId)) {
            if (header.storeId() != null && !header.storeId().equals(storeId)) {
                continue;
            }
            try {
                AuthorizedContext ctx = support.storeContext(header, storeId);
                if (support.can(ctx, InventorySupport.VIEW)) {
                    return InventorySupport.withStore(ctx, doc.storeId);
                }
            } catch (RuntimeException ignored) {
                // no access to this store; try the other one
            }
        }
        throw BusinessException.notFound("Inventory document");
    }

    private static void requireStatus(Header doc, String status) {
        if (!status.equals(doc.status)) {
            throw invalidStatus(doc);
        }
    }

    private static BusinessException invalidStatus(Header doc) {
        return BusinessException.conflict("INVALID_STATUS",
                "Document " + doc.docNo + " is " + doc.status.toLowerCase().replace('_', ' '));
    }

    private static void checkVersion(Header doc, Long version) {
        if (version == null || version != doc.version) {
            throw new ObjectOptimisticLockingFailureException("inventory_document", doc.id);
        }
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    // ------------------------------------------------------------------ DTO

    private DocumentDto toDto(AuthorizedContext header, Header h, AuthorizedContext storeCtx) {
        AuthorizedContext docStore = InventorySupport.withStore(header, h.storeId);
        boolean canType = support.can(docStore, permissionFor(h.docType));
        boolean canApprove = support.can(docStore, InventorySupport.APPROVE);
        boolean needsApproval = APPROVAL_TYPES.contains(h.docType)
                && support.configBoolean(docStore, "inventory.adjustment_requires_approval");
        boolean selfOk = !isOwnDocument(h, header.userId())
                || support.configBoolean(docStore, "inventory.allow_self_approval");
        boolean draft = "DRAFT".equals(h.status);
        boolean pending = "PENDING_APPROVAL".equals(h.status);
        Actions actions = new Actions(draft && canType, draft && canType, pending && canApprove && selfOk,
                pending && canApprove, (draft || pending) && (canType || canApprove), needsApproval);

        List<LineDto> lines = jdbc.query("""
                        SELECT l.id, l.line_no, l.product_id, p.code AS product_code, p.name AS product_name, p.strength,
                               pu.code AS pack_unit_code, p.allow_loose_sale, l.batch_id,
                               coalesce(b.batch_no, l.batch_no) AS batch_no, coalesce(b.mfg_date, l.mfg_date) AS mfg_date,
                               coalesce(b.expiry_date, l.expiry_date) AS expiry_date, coalesce(b.mrp, l.mrp) AS mrp,
                               coalesce(b.cost_price, l.cost_price) AS cost_price,
                               coalesce(b.selling_price, l.selling_price) AS selling_price,
                               coalesce(b.supplier_id, l.supplier_id) AS supplier_id, su.name AS supplier_name,
                               l.quantity, l.system_quantity, l.counted_quantity, b.quantity_available,
                               l.reason_code, l.remarks
                        FROM inventory_document_lines l
                        JOIN products p ON p.id = l.product_id
                        JOIN units pu ON pu.id = p.pack_unit_id
                        LEFT JOIN stock_batches b ON b.id = l.batch_id
                        LEFT JOIN suppliers su ON su.id = coalesce(b.supplier_id, l.supplier_id)
                        WHERE l.document_id = :id ORDER BY l.line_no""",
                Map.of("id", h.id), (rs, i) -> new LineDto(rs.getObject("id", UUID.class), rs.getInt("line_no"),
                        rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                        rs.getString("product_name"), rs.getString("strength"), rs.getString("pack_unit_code"),
                        rs.getBoolean("allow_loose_sale"), rs.getObject("batch_id", UUID.class),
                        rs.getString("batch_no"), rs.getObject("mfg_date", LocalDate.class),
                        rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("mrp"),
                        rs.getBigDecimal("cost_price"), rs.getBigDecimal("selling_price"),
                        rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("system_quantity"),
                        rs.getBigDecimal("counted_quantity"), rs.getBigDecimal("quantity_available"),
                        rs.getString("reason_code"), rs.getString("remarks")));

        return jdbc.query("""
                        SELECT d.*, s.name AS store_name, ts.name AS target_store_name, pc.name AS category_name,
                               uc.full_name AS created_name, us.full_name AS submitted_name, ua.full_name AS approved_name,
                               ur.full_name AS rejected_name, up.full_name AS posted_name, ux.full_name AS cancelled_name
                        FROM inventory_documents d
                        JOIN stores s ON s.id = d.store_id
                        LEFT JOIN stores ts ON ts.id = d.target_store_id
                        LEFT JOIN product_categories pc ON pc.id = d.count_category_id
                        LEFT JOIN user_profiles uc ON uc.user_id = d.created_by
                        LEFT JOIN user_profiles us ON us.user_id = d.submitted_by
                        LEFT JOIN user_profiles ua ON ua.user_id = d.approved_by
                        LEFT JOIN user_profiles ur ON ur.user_id = d.rejected_by
                        LEFT JOIN user_profiles up ON up.user_id = d.posted_by
                        LEFT JOIN user_profiles ux ON ux.user_id = d.cancelled_by
                        WHERE d.id = :id""",
                Map.of("id", h.id), rs -> {
                    rs.next();
                    return new DocumentDto(rs.getObject("id", UUID.class), rs.getString("doc_type"),
                            rs.getString("doc_no"), rs.getObject("doc_date", LocalDate.class), rs.getString("status"),
                            rs.getObject("store_id", UUID.class), rs.getString("store_name"),
                            rs.getObject("target_store_id", UUID.class), rs.getString("target_store_name"),
                            rs.getString("reason"), rs.getString("remarks"),
                            rs.getObject("count_category_id", UUID.class), rs.getString("category_name"),
                            rs.getObject("created_by", UUID.class), rs.getString("created_name"),
                            instant(rs, "created_at"), rs.getString("submitted_name"), instant(rs, "submitted_at"),
                            rs.getString("approved_name"), instant(rs, "approved_at"), rs.getString("rejected_name"),
                            instant(rs, "rejected_at"), rs.getString("rejection_reason"), rs.getString("posted_name"),
                            instant(rs, "posted_at"), rs.getString("cancelled_name"), instant(rs, "cancelled_at"),
                            lines, actions, rs.getLong("version"));
                });
    }

    private void audit(AuthorizedContext ctx, Header doc, String action, Object after, Map<String, Object> details) {
        Map<String, Object> all = new HashMap<>();
        all.put("docNo", doc.docNo);
        all.put("docType", doc.docType);
        if (details != null) {
            all.putAll(details);
        }
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .storeId(doc.storeId).actorUserId(ctx.userId()).category(AuditCategory.DATA).action(action)
                .entityType("inventory_document").entityId(doc.id).after(after).details(all).build());
    }
}
