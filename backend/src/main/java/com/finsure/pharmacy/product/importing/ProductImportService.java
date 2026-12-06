package com.finsure.pharmacy.product.importing;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.common.api.ApiError;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.catalog.entity.Manufacturer;
import com.finsure.pharmacy.catalog.entity.MeasurementUnit;
import com.finsure.pharmacy.catalog.entity.ProductCategory;
import com.finsure.pharmacy.catalog.entity.TaxCategory;
import com.finsure.pharmacy.catalog.repository.ManufacturerRepository;
import com.finsure.pharmacy.catalog.repository.MeasurementUnitRepository;
import com.finsure.pharmacy.catalog.repository.ProductCategoryRepository;
import com.finsure.pharmacy.catalog.repository.TaxCategoryRepository;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.product.ProductService;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductRequest;
import com.finsure.pharmacy.product.importing.ProductImportDtos.ImportResult;
import com.finsure.pharmacy.product.importing.ProductImportDtos.RowError;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bulk creation of catalogue products from an Excel (.xlsx) sheet. Every row goes through the
 * same rules as the product form ({@link ProductService#createInternal}); the import is all or
 * nothing, and a preview (dry run) reports every row's problems without creating anything.
 */
@Slf4j
@Service
public class ProductImportService {

    public static final int MAX_ROWS = 1000;
    private static final String MANAGE = "PRODUCT_MANAGE";

    /** Sheet columns: header, request field, required. The order is the template's order. */
    enum Col {
        CODE("Code", "code", false),
        NAME("Name", "name", true),
        GENERIC_NAME("Generic name", "genericName", false),
        COMPOSITION("Composition", "composition", false),
        MANUFACTURER("Manufacturer", "manufacturerId", false),
        CATEGORY("Category", "categoryId", false),
        PRODUCT_TYPE("Product type", "productType", true),
        DOSAGE_FORM("Dosage form", "dosageForm", false),
        STRENGTH("Strength", "strength", false),
        PACK_UNIT("Pack unit", "packUnitId", true),
        BASE_UNIT("Base unit", "baseUnitId", true),
        UNITS_PER_PACK("Units per pack", "unitsPerPack", true),
        ALLOW_LOOSE_SALE("Allow loose sale", "allowLooseSale", false),
        HSN_CODE("HSN code", "hsnCode", true),
        TAX_CATEGORY("Tax category", "taxCategoryId", true),
        MRP("MRP", "mrp", true),
        PURCHASE_PRICE("Purchase price", "purchasePrice", false),
        SELLING_PRICE("Selling price", "sellingPrice", true),
        PTR("PTR", "ptr", false),
        PTS("PTS", "pts", false),
        SCHEDULE("Schedule", "schedule", false),
        PRESCRIPTION_REQUIRED("Prescription required", "prescriptionRequired", false),
        BARCODE("Barcode", "barcode", false);

        final String header;
        final String field;
        final boolean required;

        Col(String header, String field, boolean required) {
            this.header = header;
            this.field = field;
            this.required = required;
        }

        static String headerOf(String field) {
            for (Col c : values()) {
                if (c.field.equals(field)) {
                    return c.header;
                }
            }
            return field;
        }
    }

    static final List<String> PRODUCT_TYPES = List.of("MEDICINE", "OTC", "SURGICAL", "COSMETIC", "NUTRITION",
            "AYURVEDIC", "HOMEOPATHIC", "DEVICE", "GENERAL");
    static final List<String> DOSAGE_FORMS = List.of("TABLET", "CAPSULE", "SYRUP", "SUSPENSION", "INJECTION",
            "OINTMENT", "CREAM", "GEL", "DROPS", "INHALER", "POWDER", "SOLUTION", "SPRAY", "LOTION", "SUPPOSITORY",
            "PATCH", "OTHER");
    static final List<String> SCHEDULES = List.of("NONE", "G", "H", "H1", "X", "NARCOTIC");

    private final ProductService productService;
    private final MeasurementUnitRepository unitRepository;
    private final TaxCategoryRepository taxRepository;
    private final ManufacturerRepository manufacturerRepository;
    private final ProductCategoryRepository categoryRepository;
    private final MasterDataSupport support;
    private final AuditService auditService;
    private final Validator validator;
    private final TransactionTemplate tx;

    public ProductImportService(ProductService productService, MeasurementUnitRepository unitRepository,
                                TaxCategoryRepository taxRepository, ManufacturerRepository manufacturerRepository,
                                ProductCategoryRepository categoryRepository, MasterDataSupport support,
                                AuditService auditService, Validator validator,
                                PlatformTransactionManager transactionManager) {
        this.productService = productService;
        this.unitRepository = unitRepository;
        this.taxRepository = taxRepository;
        this.manufacturerRepository = manufacturerRepository;
        this.categoryRepository = categoryRepository;
        this.support = support;
        this.auditService = auditService;
        this.validator = validator;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------ import

    /**
     * Reads the sheet and creates its products in one transaction. With {@code dryRun} the
     * transaction is always rolled back; otherwise it commits only when no row has an error.
     */
    public ImportResult importFile(MultipartFile file, boolean dryRun) {
        AuthorizedContext ctx = support.context(MANAGE);
        List<ParsedRow> rows = parse(file);
        References refs = references(ctx);

        List<RowError> errors = new ArrayList<>();
        List<ParsedRow> resolved = new ArrayList<>();
        for (ParsedRow row : rows) {
            ProductRequest request = toRequest(row, refs, errors);
            if (request == null) {
                continue;
            }
            List<RowError> violations = validator.validate(request).stream()
                    .sorted(Comparator.comparing((ConstraintViolation<ProductRequest> v) -> v.getPropertyPath().toString()))
                    .map(v -> new RowError(row.number(), Col.headerOf(v.getPropertyPath().toString()), v.getMessage()))
                    .toList();
            if (violations.isEmpty()) {
                resolved.add(row.withRequest(request));
            } else {
                errors.addAll(violations);
            }
        }

        int[] created = {0};
        boolean committed = Boolean.TRUE.equals(tx.execute(status -> {
            for (ParsedRow row : resolved) {
                try {
                    productService.createInternal(ctx, row.request());
                    created[0]++;
                } catch (BusinessException e) {
                    errors.add(businessError(row.number(), e));
                } catch (RuntimeException e) {
                    // A database error aborts the transaction: report it and stop checking further rows.
                    log.warn("Product import stopped at row {}: {}", row.number(), e.toString());
                    errors.add(new RowError(row.number(), null, "Could not be saved: " + rootMessage(e)));
                    break;
                }
            }
            if (dryRun || !errors.isEmpty()) {
                status.setRollbackOnly();
                return false;
            }
            auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                    .category(AuditCategory.DATA).action("PRODUCTS_IMPORTED").entityType("product")
                    .details(Map.of("fileName", String.valueOf(file.getOriginalFilename()), "created", created[0]))
                    .build());
            return true;
        }));

        errors.sort(Comparator.comparingInt(RowError::row));
        Map<Integer, Boolean> rowsWithErrors = errors.stream()
                .collect(Collectors.toMap(RowError::row, e -> true, (a, b) -> a));
        int valid = (int) rows.stream().filter(r -> !rowsWithErrors.containsKey(r.number())).count();
        return new ImportResult(rows.size(), valid, committed ? created[0] : 0, committed, List.copyOf(errors));
    }

    private static RowError businessError(int row, BusinessException e) {
        List<ApiError.FieldError> fields = e.getFieldErrors();
        String column = fields.isEmpty() || fields.get(0).field() == null ? null : Col.headerOf(fields.get(0).field());
        return new RowError(row, column, e.getMessage());
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String message = t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message.lines().findFirst().orElse(message);
    }

    // ------------------------------------------------------------ parsing

    record ParsedRow(int number, Map<Col, Cell> cells, ProductRequest request) {
        ParsedRow withRequest(ProductRequest r) {
            return new ParsedRow(number, cells, r);
        }
    }

    private List<ParsedRow> parse(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        if (file.isEmpty() || !name.endsWith(".xlsx")) {
            throw BusinessException.badRequest("INVALID_IMPORT_FILE", "Choose an Excel workbook (.xlsx)");
        }
        try (InputStream in = file.getInputStream(); Workbook wb = new XSSFWorkbook(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) {
                throw BusinessException.badRequest("INVALID_IMPORT_FILE", "The first sheet is empty");
            }
            Map<Col, Integer> columns = columns(header);
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            List<ParsedRow> rows = new ArrayList<>();
            for (int i = header.getRowNum() + 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) {
                    continue;
                }
                Map<Col, Cell> cells = new EnumMap<>(Col.class);
                boolean blank = true;
                for (Map.Entry<Col, Integer> c : columns.entrySet()) {
                    Cell cell = row.getCell(c.getValue());
                    if (cell != null && StringUtils.hasText(FORMAT.formatCellValue(cell, evaluator))) {
                        cells.put(c.getKey(), cell);
                        blank = false;
                    }
                }
                if (blank) {
                    continue;
                }
                if (rows.size() == MAX_ROWS) {
                    throw BusinessException.badRequest("IMPORT_TOO_MANY_ROWS",
                            "The sheet has more than " + MAX_ROWS + " products: split it into smaller files");
                }
                rows.add(new ParsedRow(i + 1, cells, null));
            }
            if (rows.isEmpty()) {
                throw BusinessException.badRequest("INVALID_IMPORT_FILE", "The sheet has no product rows");
            }
            return rows;
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw BusinessException.badRequest("INVALID_IMPORT_FILE", "The file could not be read as an Excel workbook (.xlsx)");
        }
    }

    private static final DataFormatter FORMAT = new DataFormatter(Locale.ROOT);
    private static Map<Col, Integer> columns(Row header) {
        Map<String, Col> byKey = new HashMap<>();
        for (Col c : Col.values()) {
            byKey.put(key(c.header), c);
        }
        Map<Col, Integer> columns = new EnumMap<>(Col.class);
        for (Cell cell : header) {
            Col col = byKey.get(key(FORMAT.formatCellValue(cell)));
            if (col != null && !columns.containsKey(col)) {
                columns.put(col, cell.getColumnIndex());
            }
        }
        List<String> missing = new ArrayList<>();
        for (Col c : Col.values()) {
            if (c.required && !columns.containsKey(c)) {
                missing.add(c.header);
            }
        }
        if (!missing.isEmpty()) {
            throw BusinessException.badRequest("INVALID_IMPORT_FILE",
                    "Missing columns: " + String.join(", ", missing) + ". Download the template for the expected headers.");
        }
        return columns;
    }

    private static String key(String header) {
        return header == null ? "" : header.replaceAll("[\\s*_]", "").toLowerCase(Locale.ROOT);
    }

    /** Builds the request of a row; returns null (with errors added) when a cell can't be read or matched. */
    private ProductRequest toRequest(ParsedRow row, References refs, List<RowError> errors) {
        Cells c = new Cells(row, errors);
        String productType = c.upper(Col.PRODUCT_TYPE);
        String schedule = c.upper(Col.SCHEDULE);
        if ("NDPS".equals(schedule)) {
            schedule = "NARCOTIC";
        }
        UUID packUnit = c.ref(Col.PACK_UNIT, refs.units, "Unit");
        ProductRequest request = new ProductRequest(
                c.text(Col.CODE),
                c.text(Col.NAME),
                c.text(Col.GENERIC_NAME),
                c.text(Col.COMPOSITION),
                c.ref(Col.MANUFACTURER, refs.manufacturers, "Manufacturer"),
                c.ref(Col.CATEGORY, refs.categories, "Category"),
                productType,
                c.upper(Col.DOSAGE_FORM),
                c.text(Col.STRENGTH),
                packUnit,
                c.ref(Col.BASE_UNIT, refs.units, "Unit"),
                c.integer(Col.UNITS_PER_PACK),
                c.bool(Col.ALLOW_LOOSE_SALE),
                c.text(Col.HSN_CODE),
                c.ref(Col.TAX_CATEGORY, refs.taxes, "Tax category"),
                c.decimal(Col.MRP),
                c.decimal(Col.PURCHASE_PRICE),
                c.decimal(Col.SELLING_PRICE),
                c.decimal(Col.PTR),
                c.decimal(Col.PTS),
                schedule == null ? "NONE" : schedule,
                c.bool(Col.PRESCRIPTION_REQUIRED),
                null,
                c.text(Col.BARCODE),
                null);
        return c.failed ? null : request;
    }

    /** Typed reading of one row's cells; a value that can't be read adds a row error. */
    private static final class Cells {
        private final ParsedRow row;
        private final List<RowError> errors;
        boolean failed;

        Cells(ParsedRow row, List<RowError> errors) {
            this.row = row;
            this.errors = errors;
        }

        String text(Col col) {
            Cell cell = row.cells().get(col);
            if (cell == null) {
                return null;
            }
            String value = switch (cell.getCellType()) {
                case FORMULA -> cachedText(cell);
                // Plain digits: a barcode or HSN typed as a number must not come back as 8.9E+12.
                case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                default -> FORMAT.formatCellValue(cell);
            };
            return StringUtils.hasText(value) ? value.trim() : null;
        }

        private static String cachedText(Cell cell) {
            return switch (cell.getCachedFormulaResultType()) {
                case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                case STRING -> cell.getStringCellValue();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> null;
            };
        }

        String upper(Col col) {
            String v = text(col);
            return v == null ? null : v.toUpperCase(Locale.ROOT).replace(' ', '_');
        }

        BigDecimal decimal(Col col) {
            Cell cell = row.cells().get(col);
            if (cell == null) {
                return null;
            }
            if (cell.getCellType() == CellType.NUMERIC
                    || (cell.getCellType() == CellType.FORMULA && cell.getCachedFormulaResultType() == CellType.NUMERIC)) {
                return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros();
            }
            String v = text(col);
            try {
                return v == null ? null : new BigDecimal(v.replace(",", "").replace("₹", "").trim());
            } catch (NumberFormatException e) {
                return fail(col, "'" + v + "' is not a number");
            }
        }

        Integer integer(Col col) {
            BigDecimal v = decimal(col);
            if (v == null) {
                return null;
            }
            try {
                return v.intValueExact();
            } catch (ArithmeticException e) {
                return fail(col, "must be a whole number");
            }
        }

        boolean bool(Col col) {
            String v = text(col);
            if (v == null) {
                return false;
            }
            return switch (v.toLowerCase(Locale.ROOT)) {
                case "y", "yes", "true", "1" -> true;
                case "n", "no", "false", "0" -> false;
                default -> {
                    fail(col, "use Yes or No");
                    yield false;
                }
            };
        }

        UUID ref(Col col, Lookup lookup, String what) {
            String v = text(col);
            if (v == null) {
                return null;
            }
            List<UUID> matches = lookup.find(v);
            if (matches.isEmpty()) {
                return fail(col, what + " '" + v + "' not found: add it in Product setup first");
            }
            if (matches.size() > 1) {
                return fail(col, what + " '" + v + "' matches more than one entry: use the exact code or 'Parent > Child'");
            }
            return matches.get(0);
        }

        private <T> T fail(Col col, String message) {
            errors.add(new RowError(row.number(), col.header, message));
            failed = true;
            return null;
        }
    }

    // ------------------------------------------------------------ references

    /** Case-insensitive lookup of a master record by any of its names (code, name, short name). */
    private static final class Lookup {
        private final Map<String, List<UUID>> byName = new HashMap<>();

        void add(UUID id, String... names) {
            for (String n : names) {
                if (StringUtils.hasText(n)) {
                    List<UUID> ids = byName.computeIfAbsent(n.trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>());
                    if (!ids.contains(id)) {
                        ids.add(id);
                    }
                }
            }
        }

        List<UUID> find(String name) {
            return byName.getOrDefault(name.trim().replaceAll("\\s*>\\s*", " > ").toLowerCase(Locale.ROOT), List.of());
        }
    }

    private record References(Lookup units, Lookup taxes, Lookup manufacturers, Lookup categories) {
    }

    private References references(AuthorizedContext ctx) {
        UUID orgId = ctx.organizationId();
        Lookup units = new Lookup();
        unitRepository.findByOrganizationIdOrderByName(orgId).forEach(u -> units.add(u.getId(), u.getCode(), u.getName()));
        Lookup taxes = new Lookup();
        taxRepository.findByOrganizationIdOrderByName(orgId).forEach(t -> taxes.add(t.getId(), t.getCode(), t.getName()));
        Lookup manufacturers = new Lookup();
        manufacturerRepository.findByOrganizationIdOrderByName(orgId)
                .forEach(m -> manufacturers.add(m.getId(), m.getName(), m.getShortName()));
        Lookup categories = new Lookup();
        List<ProductCategory> all = categoryRepository.findByOrganizationIdOrderByName(orgId);
        Map<UUID, String> names = all.stream().collect(Collectors.toMap(ProductCategory::getId, ProductCategory::getName));
        for (ProductCategory c : all) {
            String parent = c.getParentId() == null ? null : names.get(c.getParentId());
            categories.add(c.getId(), c.getName(), parent == null ? null : parent + " > " + c.getName());
        }
        return new References(units, taxes, manufacturers, categories);
    }

    // ------------------------------------------------------------ template

    /** A workbook with the expected headers, an example row and the organization's valid values. */
    public byte[] template() {
        AuthorizedContext ctx = support.context(MANAGE);
        UUID orgId = ctx.organizationId();
        List<MeasurementUnit> units = active(unitRepository.findByOrganizationIdOrderByName(orgId), MeasurementUnit::isActive);
        List<TaxCategory> taxes = active(taxRepository.findByOrganizationIdOrderByName(orgId), TaxCategory::isActive);
        List<Manufacturer> manufacturers = active(manufacturerRepository.findByOrganizationIdOrderByName(orgId),
                Manufacturer::isActive);
        List<ProductCategory> allCategories = categoryRepository.findByOrganizationIdOrderByName(orgId);
        Map<UUID, String> categoryNames = allCategories.stream()
                .collect(Collectors.toMap(ProductCategory::getId, ProductCategory::getName));
        List<String> categories = allCategories.stream().filter(ProductCategory::isActive)
                .map(c -> c.getParentId() == null || categoryNames.get(c.getParentId()) == null ? c.getName()
                        : categoryNames.get(c.getParentId()) + " > " + c.getName())
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle();
            Font font = wb.createFont();
            font.setBold(true);
            bold.setFont(font);
            CellStyle textStyle = wb.createCellStyle();
            textStyle.setDataFormat(wb.createDataFormat().getFormat("@"));

            Sheet products = wb.createSheet("Products");
            Row header = products.createRow(0);
            Col[] cols = Col.values();
            for (int i = 0; i < cols.length; i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(cols[i].required ? cols[i].header + " *" : cols[i].header);
                cell.setCellStyle(bold);
                if (cols[i] == Col.HSN_CODE || cols[i] == Col.BARCODE || cols[i] == Col.CODE) {
                    products.setDefaultColumnStyle(i, textStyle);
                }
            }
            Map<Col, Object> example = new LinkedHashMap<>();
            example.put(Col.NAME, "Paracetamol 500");
            example.put(Col.GENERIC_NAME, "Paracetamol");
            example.put(Col.MANUFACTURER, manufacturers.isEmpty() ? "" : manufacturers.get(0).getName());
            example.put(Col.CATEGORY, categories.isEmpty() ? "" : categories.get(0));
            example.put(Col.PRODUCT_TYPE, "MEDICINE");
            example.put(Col.DOSAGE_FORM, "TABLET");
            example.put(Col.STRENGTH, "500 mg");
            example.put(Col.PACK_UNIT, unitCode(units, "STRIP"));
            example.put(Col.BASE_UNIT, unitCode(units, "TAB"));
            example.put(Col.UNITS_PER_PACK, 10);
            example.put(Col.ALLOW_LOOSE_SALE, "Yes");
            example.put(Col.HSN_CODE, "30049099");
            example.put(Col.TAX_CATEGORY, taxes.stream().filter(t -> "GST5".equals(t.getCode())).findFirst()
                    .or(() -> taxes.stream().findFirst()).map(TaxCategory::getCode).orElse(""));
            example.put(Col.MRP, 50);
            example.put(Col.PURCHASE_PRICE, 32);
            example.put(Col.SELLING_PRICE, 45);
            example.put(Col.SCHEDULE, "NONE");
            example.put(Col.PRESCRIPTION_REQUIRED, "No");
            Row sample = products.createRow(1);
            for (Map.Entry<Col, Object> e : example.entrySet()) {
                Cell cell = sample.createCell(e.getKey().ordinal());
                if (e.getValue() instanceof Number n) {
                    cell.setCellValue(n.doubleValue());
                } else {
                    cell.setCellValue(String.valueOf(e.getValue()));
                    if (e.getKey() == Col.HSN_CODE) {
                        cell.setCellStyle(textStyle);
                    }
                }
            }
            for (int i = 0; i < cols.length; i++) {
                products.setColumnWidth(i, Math.max(12, cols[i].header.length() + 4) * 256);
            }
            products.createFreezePane(0, 1);

            Sheet lists = wb.createSheet("Lists");
            List<List<String>> columns = List.of(
                    units.stream().map(u -> u.getCode() + " - " + u.getName()).toList(),
                    taxes.stream().map(t -> t.getCode() + " - " + t.getName()).toList(),
                    manufacturers.stream().map(Manufacturer::getName).toList(),
                    categories, PRODUCT_TYPES, DOSAGE_FORMS, SCHEDULES);
            String[] titles = {"Units (code - name)", "Tax categories (code - name)", "Manufacturers",
                    "Categories", "Product types", "Dosage forms", "Schedules"};
            Row listHeader = lists.createRow(0);
            for (int i = 0; i < titles.length; i++) {
                Cell cell = listHeader.createCell(i);
                cell.setCellValue(titles[i]);
                cell.setCellStyle(bold);
                List<String> values = columns.get(i);
                for (int r = 0; r < values.size(); r++) {
                    Row row = lists.getRow(r + 1) == null ? lists.createRow(r + 1) : lists.getRow(r + 1);
                    row.createCell(i).setCellValue(values.get(r));
                }
                lists.setColumnWidth(i, 32 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not build the product import template", e);
        }
    }

    private static String unitCode(List<MeasurementUnit> units, String preferred) {
        return units.stream().filter(u -> preferred.equals(u.getCode())).findFirst()
                .or(() -> units.stream().findFirst()).map(MeasurementUnit::getCode).orElse("");
    }

    private static <T> List<T> active(List<T> all, Function<T, Boolean> isActive) {
        return all.stream().filter(isActive::apply).toList();
    }
}
