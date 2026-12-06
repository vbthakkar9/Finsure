package com.finsure.reporting.export;

import com.finsure.reporting.ReportModel.Column;
import com.finsure.reporting.ReportModel.ColumnType;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * PDF (A4 landscape): title, filters, a table whose header repeats on every page, a totals row
 * and "Page n" with the generation time in the footer. Amounts are in rupees (the standard PDF
 * fonts have no ₹ glyph, so the title says "Amounts in INR").
 */
final class PdfReportWriter implements ReportWriter {

    private static final Font TITLE = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 13);
    private static final Font SMALL = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.DARK_GRAY);
    private static final Font HEAD = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f);
    private static final Font CELL = FontFactory.getFont(FontFactory.HELVETICA, 7.5f);
    private static final Font TOTAL = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f);

    private final OutputStream out;
    private final Document document = new Document(PageSize.A4.rotate(), 24, 24, 28, 32);
    private PdfPTable table;
    private List<Column> columns;

    PdfReportWriter(OutputStream out) {
        this.out = out;
    }

    @Override
    public void begin(Meta meta, List<Column> columns) throws IOException {
        this.columns = columns;
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            String footer = meta.title() + " · generated " + ExportFormat.DATETIME.format(meta.generatedAt()
                    .atZone(ExportFormat.ZONE)) + " by " + meta.generatedBy();
            writer.setPageEvent(new PdfPageEventHelper() {
                @Override
                public void onEndPage(PdfWriter w, Document d) {
                    ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_LEFT,
                            new Phrase(footer, SMALL), d.left(), d.bottom() - 16, 0);
                    ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_RIGHT,
                            new Phrase("Page " + w.getPageNumber(), SMALL), d.right(), d.bottom() - 16, 0);
                }
            });
            document.addTitle(meta.title());
            document.open();
            document.add(new Paragraph(meta.title(), TITLE));
            for (String f : meta.filters()) {
                document.add(new Paragraph(f, SMALL));
            }
            document.add(new Paragraph("Amounts in INR", SMALL));
            table = new PdfPTable(columns.size());
            table.setWidthPercentage(100);
            table.setSpacingBefore(8);
            float[] widths = new float[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                widths[i] = columns.get(i).type() == ColumnType.TEXT ? 3f : 1.6f;
            }
            table.setWidths(widths);
            for (Column c : columns) {
                PdfPCell cell = new PdfPCell(new Phrase(c.label(), HEAD));
                cell.setBackgroundColor(new Color(230, 230, 230));
                cell.setHorizontalAlignment(numeric(c) ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
                cell.setPadding(3);
                table.addCell(cell);
            }
            table.setHeaderRows(1);
        } catch (DocumentException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void row(Map<String, Object> row) {
        for (Column c : columns) {
            table.addCell(cell(ExportFormat.display(row.get(c.key()), c.type()), c, CELL, false));
        }
    }

    @Override
    public void end(Map<String, BigDecimal> totals) throws IOException {
        try {
            if (!totals.isEmpty()) {
                for (int i = 0; i < columns.size(); i++) {
                    Column c = columns.get(i);
                    BigDecimal t = totals.get(c.key());
                    String text = t != null ? ExportFormat.display(t, c.type()) : i == 0 ? "Total" : "";
                    table.addCell(cell(text, c, TOTAL, true));
                }
            }
            document.add(table);
        } catch (DocumentException e) {
            throw new IOException(e);
        }
    }

    private static PdfPCell cell(String text, Column c, Font font, boolean total) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setHorizontalAlignment(numeric(c) ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT);
        cell.setPadding(2.5f);
        cell.setBorder(total ? Rectangle.TOP : Rectangle.BOTTOM);
        cell.setBorderColor(total ? Color.BLACK : new Color(220, 220, 220));
        return cell;
    }

    private static boolean numeric(Column c) {
        return switch (c.type()) {
            case MONEY, QTY, NUMBER, PERCENT -> true;
            default -> false;
        };
    }

    @Override
    public void close() {
        if (document.isOpen()) {
            document.close();
        }
    }
}
