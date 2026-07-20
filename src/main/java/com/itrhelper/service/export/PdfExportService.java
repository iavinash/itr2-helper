package com.itrhelper.service.export;

import com.itrhelper.model.*;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Renders the {@link ItrCheatSheet} as a printable PDF "helper sheet" —
 * one section per ITR-2 schedule, each row showing the form field
 * reference, label, the value to type in, and the source note. Rows the
 * parser couldn't confidently fill are highlighted so they're impossible
 * to miss while filling the actual return.
 */
@Service
public class PdfExportService {

    private static final Font TITLE_FONT = new Font(Font.HELVETICA, 18, Font.BOLD, new Color(0x1B, 0x2A, 0x4A));
    private static final Font SECTION_FONT = new Font(Font.HELVETICA, 13, Font.BOLD, new Color(0x1B, 0x2A, 0x4A));
    private static final Font HEADER_FONT = new Font(Font.HELVETICA, 9, Font.BOLD, Color.WHITE);
    private static final Font CELL_FONT = new Font(Font.HELVETICA, 9, Font.NORMAL, Color.BLACK);
    private static final Font FLAGGED_FONT = new Font(Font.HELVETICA, 9, Font.BOLDITALIC, new Color(0xB0, 0x20, 0x20));
    private static final Font NOTE_FONT = new Font(Font.HELVETICA, 8, Font.ITALIC, new Color(0x55, 0x55, 0x55));

    public byte[] export(ItrCheatSheet sheet) {
        Document document = new Document(PageSize.A4, 36, 36, 54, 36);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(document, out);
            document.open();

            Paragraph title = new Paragraph("ITR-2 Filing Cheat Sheet — AY " + nullToEmpty(sheet.getAssessmentYear()), TITLE_FONT);
            title.setSpacingAfter(4);
            document.add(title);
            Paragraph subtitle = new Paragraph("Generated " + sheet.getGeneratedAt() + ". For personal reference only — cross-check every figure before submitting your return.", NOTE_FONT);
            subtitle.setSpacingAfter(16);
            document.add(subtitle);

            addSection(document, "Schedule Salary", sheet.getScheduleSalary().getLines());
            addSection(document, "Schedule CG — Section A (STCG u/s 111A)", sheet.getScheduleCG().getSectionA_stcg111A());
            addSection(document, "Schedule CG — Section B (LTCG u/s 112A)", sheet.getScheduleCG().getSectionB_ltcg112A());
            addQuarterlyTable(document, sheet.getScheduleCG().getQuarterlyBreakdown());

            if (sheet.getScheduleFA().isApplicable()) {
                addForeignAssetsSection(document, sheet.getScheduleFA());
            }
            if (sheet.getScheduleAL().isApplicable()) {
                addSection(document, "Schedule AL (Assets & Liabilities)", sheet.getScheduleAL().getMovableAssetLines());
            }
            addSection(document, "Schedule TDS1 (Salary TDS)", sheet.getScheduleTDS().getTds1Lines());

            if (!sheet.getWarnings().isEmpty()) {
                addWarnings(document, sheet.getWarnings());
            }

            document.close();
        } catch (DocumentException e) {
            throw new RuntimeException("Failed to generate PDF export", e);
        }
        return out.toByteArray();
    }

    private void addSection(Document document, String heading, List<CheatSheetLine> lines) throws DocumentException {
        if (lines.isEmpty()) return;

        Paragraph header = new Paragraph(heading, SECTION_FONT);
        header.setSpacingBefore(14);
        header.setSpacingAfter(6);
        document.add(header);

        PdfPTable table = new PdfPTable(new float[]{1.2f, 3f, 1.6f, 3f});
        table.setWidthPercentage(100);

        addHeaderCell(table, "Field Ref");
        addHeaderCell(table, "Label");
        addHeaderCell(table, "Value");
        addHeaderCell(table, "Source Note");

        for (CheatSheetLine line : lines) {
            table.addCell(dataCell(nullToEmpty(line.getFormFieldRef()), CELL_FONT));
            table.addCell(dataCell(nullToEmpty(line.getLabel()), CELL_FONT));

            String valueText;
            Font valueFont;
            if (line.getAmount() != null) {
                valueText = "₹ " + line.getAmount().toPlainString();
                valueFont = CELL_FONT;
            } else if (line.getTextValue() != null) {
                valueText = line.getTextValue();
                valueFont = CELL_FONT;
            } else {
                valueText = "NEEDS REVIEW";
                valueFont = FLAGGED_FONT;
            }
            table.addCell(dataCell(valueText, valueFont));
            table.addCell(dataCell(nullToEmpty(line.getSourceNote()), NOTE_FONT));
        }
        document.add(table);
    }

    private void addQuarterlyTable(Document document, List<QuarterlyBreakdown> breakdown) throws DocumentException {
        if (breakdown.isEmpty()) return;
        Paragraph header = new Paragraph("Schedule CG — Accrual/Receipt of Capital Gains (period-wise)", SECTION_FONT);
        header.setSpacingBefore(14);
        header.setSpacingAfter(6);
        document.add(header);

        PdfPTable table = new PdfPTable(new float[]{4f, 2f, 2f});
        table.setWidthPercentage(100);
        addHeaderCell(table, "Period");
        addHeaderCell(table, "STCG (111A)");
        addHeaderCell(table, "LTCG (112A)");

        for (QuarterlyBreakdown qb : breakdown) {
            table.addCell(dataCell(qb.getPeriodLabel(), CELL_FONT));
            table.addCell(dataCell("₹ " + qb.getStcgAmount().toPlainString(), CELL_FONT));
            table.addCell(dataCell("₹ " + qb.getLtcgAmount().toPlainString(), CELL_FONT));
        }
        document.add(table);
    }

    private void addForeignAssetsSection(Document document, ScheduleFA fa) throws DocumentException {
        Paragraph header = new Paragraph("Schedule FA — Foreign Equity Holdings", SECTION_FONT);
        header.setSpacingBefore(14);
        header.setSpacingAfter(6);
        document.add(header);

        Paragraph note = new Paragraph("Reported on a CALENDAR year basis (1 Jan – 31 Dec), not the financial year.", NOTE_FONT);
        note.setSpacingAfter(6);
        document.add(note);

        PdfPTable table = new PdfPTable(new float[]{2f, 1.2f, 1.3f, 1.1f, 1.4f, 1.4f, 2.5f});
        table.setWidthPercentage(100);
        addHeaderCell(table, "Entity");
        addHeaderCell(table, "Country");
        addHeaderCell(table, "Acq. Date");
        addHeaderCell(table, "Shares");
        addHeaderCell(table, "Cost (INR)");
        addHeaderCell(table, "Peak / Closing (INR)");
        addHeaderCell(table, "Review Note");

        for (ScheduleFA.ForeignEquityHolding h : fa.getHoldings()) {
            table.addCell(dataCell(nullToEmpty(h.getEntityName()), CELL_FONT));
            table.addCell(dataCell(nullToEmpty(h.getCountryName()), CELL_FONT));
            table.addCell(dataCell(h.getAcquisitionDate() != null ? h.getAcquisitionDate().toString() : "", CELL_FONT));
            table.addCell(dataCell(h.getNumberOfShares() != null ? h.getNumberOfShares().toPlainString() : "", CELL_FONT));
            table.addCell(dataCell(h.getInitialInvestmentInr() != null ? "₹ " + h.getInitialInvestmentInr().toPlainString() : "—", CELL_FONT));
            String peakClosing = (h.getPeakValueDuringYearInr() != null ? "Peak ₹" + h.getPeakValueDuringYearInr().toPlainString() : "Peak —")
                    + " / " + (h.getClosingBalanceInr() != null ? "Close ₹" + h.getClosingBalanceInr().toPlainString() : "Close —");
            table.addCell(dataCell(peakClosing, CELL_FONT));
            table.addCell(dataCell(h.isNeedsReview() ? nullToEmpty(h.getReviewNote()) : "", FLAGGED_FONT));
        }
        document.add(table);
    }

    private void addWarnings(Document document, List<String> warnings) throws DocumentException {
        Paragraph header = new Paragraph("Please review before filing", SECTION_FONT);
        header.setSpacingBefore(18);
        header.setSpacingAfter(6);
        document.add(header);

        com.lowagie.text.List list = new com.lowagie.text.List(com.lowagie.text.List.UNORDERED);
        for (String w : warnings) {
            list.add(new ListItem(w, CELL_FONT));
        }
        document.add(list);
    }

    private void addHeaderCell(PdfPTable table, String text) {
        PdfPCell cell = new PdfPCell(new Phrase(text, HEADER_FONT));
        cell.setBackgroundColor(new Color(0x1B, 0x2A, 0x4A));
        cell.setPadding(5);
        table.addCell(cell);
    }

    private PdfPCell dataCell(String text, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setPadding(5);
        return cell;
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
