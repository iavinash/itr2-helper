package com.itrhelper.service.export;

import com.itrhelper.model.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Renders the {@link ItrCheatSheet} as a downloadable .xlsx workbook —
 * one sheet per ITR-2 schedule, laid out as Field | Value | Source Note
 * so the user can keep it open side-by-side with the actual e-filing
 * utility while typing values in.
 */
@Service
public class ExcelExportService {

    public byte[] export(ItrCheatSheet sheet) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            CellStyle headerStyle = headerStyle(workbook);
            CellStyle flaggedStyle = flaggedStyle(workbook);
            CellStyle moneyStyle = moneyStyle(workbook);

            writeLineItemSheet(workbook, "Schedule Salary", sheet.getScheduleSalary().getLines(), headerStyle, flaggedStyle, moneyStyle);
            writeLineItemSheet(workbook, "Schedule CG - Sec A (STCG)", sheet.getScheduleCG().getSectionA_stcg111A(), headerStyle, flaggedStyle, moneyStyle);
            writeLineItemSheet(workbook, "Schedule CG - Sec B (LTCG)", sheet.getScheduleCG().getSectionB_ltcg112A(), headerStyle, flaggedStyle, moneyStyle);
            writeQuarterlySheet(workbook, sheet.getScheduleCG().getQuarterlyBreakdown(), headerStyle, moneyStyle);
            writeScripWiseSheet(workbook, sheet.getScheduleCG().getScripWise112A(), headerStyle, moneyStyle);
            if (sheet.getScheduleFA().isApplicable()) {
                writeForeignAssetsSheet(workbook, sheet.getScheduleFA(), headerStyle, moneyStyle);
            }
            if (sheet.getScheduleAL().isApplicable()) {
                writeLineItemSheet(workbook, "Schedule AL", sheet.getScheduleAL().getMovableAssetLines(), headerStyle, flaggedStyle, moneyStyle);
            }
            writeLineItemSheet(workbook, "Schedule TDS1", sheet.getScheduleTDS().getTds1Lines(), headerStyle, flaggedStyle, moneyStyle);
            writeWarningsSheet(workbook, sheet.getWarnings(), headerStyle);

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("Failed to generate Excel export", e);
        }
    }

    private void writeLineItemSheet(Workbook wb, String sheetName, List<CheatSheetLine> lines,
                                     CellStyle headerStyle, CellStyle flaggedStyle, CellStyle moneyStyle) {
        Sheet sheet = wb.createSheet(safeName(sheetName));
        Row header = sheet.createRow(0);
        String[] cols = {"Form Field Ref", "Label", "Value", "Source Note"};
        for (int i = 0; i < cols.length; i++) {
            Cell c = header.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(headerStyle);
        }

        int r = 1;
        for (CheatSheetLine line : lines) {
            Row row = sheet.createRow(r++);
            row.createCell(0).setCellValue(nullToEmpty(line.getFormFieldRef()));
            row.createCell(1).setCellValue(nullToEmpty(line.getLabel()));

            Cell valueCell = row.createCell(2);
            if (line.getAmount() != null) {
                valueCell.setCellValue(line.getAmount().doubleValue());
                valueCell.setCellStyle(moneyStyle);
            } else if (line.getTextValue() != null) {
                valueCell.setCellValue(line.getTextValue());
            } else {
                valueCell.setCellValue("NEEDS REVIEW");
                valueCell.setCellStyle(flaggedStyle);
            }

            row.createCell(3).setCellValue(nullToEmpty(line.getSourceNote()));
        }
        autoSize(sheet, cols.length);
    }

    private void writeQuarterlySheet(Workbook wb, List<QuarterlyBreakdown> breakdown, CellStyle headerStyle, CellStyle moneyStyle) {
        Sheet sheet = wb.createSheet("Schedule CG - Period Breakdown");
        Row header = sheet.createRow(0);
        String[] cols = {"Period", "STCG (111A)", "LTCG (112A)"};
        for (int i = 0; i < cols.length; i++) {
            Cell c = header.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(headerStyle);
        }
        int r = 1;
        for (QuarterlyBreakdown qb : breakdown) {
            Row row = sheet.createRow(r++);
            row.createCell(0).setCellValue(qb.getPeriodLabel());
            Cell stcg = row.createCell(1);
            stcg.setCellValue(qb.getStcgAmount().doubleValue());
            stcg.setCellStyle(moneyStyle);
            Cell ltcg = row.createCell(2);
            ltcg.setCellValue(qb.getLtcgAmount().doubleValue());
            ltcg.setCellStyle(moneyStyle);
        }
        autoSize(sheet, cols.length);
    }

    private void writeScripWiseSheet(Workbook wb, List<CapitalGainEntry> entries, CellStyle headerStyle, CellStyle moneyStyle) {
        Sheet sheet = wb.createSheet("Schedule 112A - Scrip-wise LTCG");
        Row header = sheet.createRow(0);
        String[] cols = {"ISIN", "Security", "Broker", "Segment", "Acquisition Date", "Sale Date", "Quantity", "Cost", "Sale Value", "FMV 31-Jan-2018", "Gain"};
        for (int i = 0; i < cols.length; i++) {
            Cell c = header.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(headerStyle);
        }
        int r = 1;
        for (CapitalGainEntry e : entries) {
            Row row = sheet.createRow(r++);
            row.createCell(0).setCellValue(nullToEmpty(e.getIsin()));
            row.createCell(1).setCellValue(nullToEmpty(e.getSecurityName()));
            row.createCell(2).setCellValue(nullToEmpty(e.getBroker()));
            row.createCell(3).setCellValue(nullToEmpty(e.getSegment()));
            row.createCell(4).setCellValue(e.getAcquisitionDate() != null ? e.getAcquisitionDate().toString() : "");
            row.createCell(5).setCellValue(e.getSaleDate() != null ? e.getSaleDate().toString() : "");
            if (e.getQuantity() != null) row.createCell(6).setCellValue(e.getQuantity().doubleValue());
            if (e.getAcquisitionCost() != null) { Cell c = row.createCell(7); c.setCellValue(e.getAcquisitionCost().doubleValue()); c.setCellStyle(moneyStyle); }
            if (e.getSaleValue() != null) { Cell c = row.createCell(8); c.setCellValue(e.getSaleValue().doubleValue()); c.setCellStyle(moneyStyle); }
            if (e.getFairMarketValue31Jan2018() != null) { Cell c = row.createCell(9); c.setCellValue(e.getFairMarketValue31Jan2018().doubleValue()); c.setCellStyle(moneyStyle); }
            else row.createCell(9).setCellValue("NOT AVAILABLE — verify manually");
            if (e.getGain() != null) { Cell c = row.createCell(10); c.setCellValue(e.getGain().doubleValue()); c.setCellStyle(moneyStyle); }
        }
        autoSize(sheet, cols.length);
    }

    private void writeForeignAssetsSheet(Workbook wb, ScheduleFA fa, CellStyle headerStyle, CellStyle moneyStyle) {
        Sheet sheet = wb.createSheet("Schedule FA");
        Row header = sheet.createRow(0);
        String[] cols = {"Entity", "Country", "Country Code", "Acquisition Date", "Shares", "Investment (INR)", "Peak Value (INR)", "Closing Value (INR)", "Review Note"};
        for (int i = 0; i < cols.length; i++) {
            Cell c = header.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(headerStyle);
        }
        int r = 1;
        for (ScheduleFA.ForeignEquityHolding h : fa.getHoldings()) {
            Row row = sheet.createRow(r++);
            row.createCell(0).setCellValue(nullToEmpty(h.getEntityName()));
            row.createCell(1).setCellValue(nullToEmpty(h.getCountryName()));
            row.createCell(2).setCellValue(nullToEmpty(h.getCountryCode()));
            row.createCell(3).setCellValue(h.getAcquisitionDate() != null ? h.getAcquisitionDate().toString() : "");
            if (h.getNumberOfShares() != null) row.createCell(4).setCellValue(h.getNumberOfShares().doubleValue());
            if (h.getInitialInvestmentInr() != null) { Cell c = row.createCell(5); c.setCellValue(h.getInitialInvestmentInr().doubleValue()); c.setCellStyle(moneyStyle); }
            if (h.getPeakValueDuringYearInr() != null) { Cell c = row.createCell(6); c.setCellValue(h.getPeakValueDuringYearInr().doubleValue()); c.setCellStyle(moneyStyle); }
            if (h.getClosingBalanceInr() != null) { Cell c = row.createCell(7); c.setCellValue(h.getClosingBalanceInr().doubleValue()); c.setCellStyle(moneyStyle); }
            row.createCell(8).setCellValue(h.isNeedsReview() ? nullToEmpty(h.getReviewNote()) : "");
        }
        autoSize(sheet, cols.length);
    }

    private void writeWarningsSheet(Workbook wb, List<String> warnings, CellStyle headerStyle) {
        if (warnings.isEmpty()) return;
        Sheet sheet = wb.createSheet("Warnings");
        Row header = sheet.createRow(0);
        Cell c = header.createCell(0);
        c.setCellValue("Please review before filing");
        c.setCellStyle(headerStyle);
        int r = 1;
        for (String w : warnings) {
            sheet.createRow(r++).createCell(0).setCellValue(w);
        }
        sheet.setColumnWidth(0, 120 * 256);
    }

    private CellStyle headerStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private CellStyle flaggedStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        Font font = wb.createFont();
        font.setColor(IndexedColors.RED.getIndex());
        font.setItalic(true);
        style.setFont(font);
        return style;
    }

    private CellStyle moneyStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        style.setDataFormat(wb.createDataFormat().getFormat("#,##,##0.00"));
        return style;
    }

    private void autoSize(Sheet sheet, int numCols) {
        for (int i = 0; i < numCols; i++) {
            sheet.autoSizeColumn(i);
        }
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private String safeName(String name) {
        return name.length() > 31 ? name.substring(0, 31) : name;
    }
}
