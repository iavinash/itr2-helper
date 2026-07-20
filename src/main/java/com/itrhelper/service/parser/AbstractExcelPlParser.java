package com.itrhelper.service.parser;

import com.itrhelper.exception.ParsingException;
import com.itrhelper.model.CapitalGainEntry;
import org.apache.poi.ss.usermodel.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared header-detection + row-extraction engine used by both
 * {@link ZerodhaPlParser}'s ICICI counterpart and any future broker parser.
 *
 * Rationale: every Indian broker's Excel P&L export carries roughly the
 * same information (symbol/ISIN, buy date+value, sell date+value, realised
 * P&L) but with different sheet names, column headers, and date formats.
 * Rather than duplicate the "find the header row by keyword" + "read each
 * data row" logic per broker, subclasses only supply:
 *   - which sheet-name keywords to look for
 *   - which column-header keyword synonyms to look for
 *   - the date format their export uses for text-formatted date cells
 */
public abstract class AbstractExcelPlParser implements BrokerPlParser {

    protected abstract String[] sheetNameKeywords();
    protected abstract String[] symbolKeys();
    protected abstract String[] isinKeys();
    protected abstract String[] qtyKeys();
    protected abstract String[] buyDateKeys();
    protected abstract String[] buyValueKeys();
    protected abstract String[] sellDateKeys();
    protected abstract String[] sellValueKeys();
    protected abstract String[] profitKeys();
    protected abstract String[] fmvKeys();
    protected abstract DateTimeFormatter textDateFormat();

    @Override
    public List<CapitalGainEntry> parse(MultipartFile file) {
        List<CapitalGainEntry> entries = new ArrayList<>();
        List<String> sheetNamesSeen = new ArrayList<>(); // populated inside try, read from catch for diagnostics

        try (InputStream is = file.getInputStream();
             Workbook workbook = WorkbookFactory.create(is)) {

            for (Sheet s : workbook) sheetNamesSeen.add(s.getSheetName());

            Sheet sheet = findSheet(workbook);
            Map<String, Integer> columnIndex = locateHeaderRow(sheet);
            int headerRowIdx = findHeaderRowIndex(sheet, columnIndex);
            DataFormatter formatter = new DataFormatter();

            for (int r = headerRowIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null || isRowEffectivelyBlank(row, formatter)) continue;

                String symbol = readString(row, columnIndex.get("symbol"), formatter);
                if (symbol == null || symbol.isBlank()) continue;

                CapitalGainEntry entry = new CapitalGainEntry();
                entry.setBroker(brokerName());
                entry.setSecurityName(symbol);
                entry.setIsin(readString(row, columnIndex.get("isin"), formatter));
                entry.setQuantity(readDecimal(row, columnIndex.get("qty"), formatter));
                entry.setAcquisitionDate(readDate(row, columnIndex.get("buyDate"), formatter));
                entry.setSaleDate(readDate(row, columnIndex.get("sellDate"), formatter));
                entry.setAcquisitionCost(readDecimal(row, columnIndex.get("buyValue"), formatter));
                entry.setSaleValue(readDecimal(row, columnIndex.get("sellValue"), formatter));

                BigDecimal profit = readDecimal(row, columnIndex.get("profit"), formatter);
                if (profit == null && entry.getSaleValue() != null && entry.getAcquisitionCost() != null) {
                    profit = entry.getSaleValue().subtract(entry.getAcquisitionCost());
                }
                entry.setGain(profit);

                if (columnIndex.get("fmv") != null) {
                    entry.setFairMarketValue31Jan2018(readDecimal(row, columnIndex.get("fmv"), formatter));
                }

                if (entry.getAcquisitionDate() != null && entry.getSaleDate() != null) {
                    entry.setLongTerm(Period.between(entry.getAcquisitionDate(), entry.getSaleDate()).toTotalMonths() >= 12);
                } else {
                    entry.setLongTerm(false);
                }

                entries.add(entry);
            }

        } catch (IOException e) {
            throw new ParsingException(brokerName() + " P&L", "Could not open the file as an Excel workbook. Please re-download the capital gains report as .xlsx.", e);
        } catch (IllegalStateException e) {
            throw new ParsingException(brokerName() + " P&L", "Recognised the file but couldn't locate the expected columns. Sheets found in this workbook: "
                    + sheetNamesSeen + ". " + e.getMessage(), e);
        }

        return entries;
    }

    /**
     * Scores every sheet against the keyword list (earlier keywords = higher
     * priority) and returns the best match across the WHOLE workbook, rather
     * than the first sheet that loosely matches. This matters because
     * Zerodha's export can contain multiple similarly-named sheets (e.g.
     * separate "Tradewise Exits" sheets for Equity vs F&O) — picking
     * whichever appears first by sheet order risks silently reading the
     * wrong segment.
     */
    private Sheet findSheet(Workbook workbook) {
        String[] keywords = sheetNameKeywords();
        Sheet best = null;
        int bestScore = Integer.MAX_VALUE; // lower index in keywords[] = better; also prefer names containing "equity"
        for (Sheet s : workbook) {
            String name = s.getSheetName().toLowerCase();
            for (int i = 0; i < keywords.length; i++) {
                if (name.contains(keywords[i])) {
                    int score = i * 10 + (name.contains("equity") ? 0 : 5) + (name.contains("f&o") || name.contains("fno") || name.contains("commodity") || name.contains("currency") ? 20 : 0);
                    if (score < bestScore) {
                        bestScore = score;
                        best = s;
                    }
                    break;
                }
            }
        }
        return best != null ? best : workbook.getSheetAt(0);
    }

    private Map<String, Integer> locateHeaderRow(Sheet sheet) {
        DataFormatter formatter = new DataFormatter();
        int lastScanRow = Math.min(sheet.getLastRowNum(), 20);

        for (int r = 0; r <= lastScanRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            Map<String, Integer> candidate = new HashMap<>();
            for (Cell cell : row) {
                String value = formatter.formatCellValue(cell).trim().toLowerCase();
                if (value.isEmpty()) continue;
                matchColumn(value, symbolKeys(), "symbol", cell.getColumnIndex(), candidate);
                matchColumn(value, isinKeys(), "isin", cell.getColumnIndex(), candidate);
                matchColumn(value, qtyKeys(), "qty", cell.getColumnIndex(), candidate);
                matchColumn(value, buyDateKeys(), "buyDate", cell.getColumnIndex(), candidate);
                matchColumn(value, buyValueKeys(), "buyValue", cell.getColumnIndex(), candidate);
                matchColumn(value, sellDateKeys(), "sellDate", cell.getColumnIndex(), candidate);
                matchColumn(value, sellValueKeys(), "sellValue", cell.getColumnIndex(), candidate);
                matchColumn(value, profitKeys(), "profit", cell.getColumnIndex(), candidate);
                matchColumn(value, fmvKeys(), "fmv", cell.getColumnIndex(), candidate);
            }
            if (candidate.containsKey("symbol") && candidate.containsKey("buyValue") && candidate.containsKey("sellValue")) {
                return candidate;
            }
        }

        // Self-diagnosing failure: report exactly what was found instead of a dead-end
        // message, since broker export formats vary and drift over time.
        StringBuilder diag = new StringBuilder();
        diag.append("Sheet used: \"").append(sheet.getSheetName()).append("\". ");
        diag.append("Rows scanned for a header: ").append(lastScanRow + 1).append(". ");
        String bestRowText = describeBestGuessHeaderRow(sheet, formatter, lastScanRow);
        if (bestRowText != null) {
            diag.append("Closest candidate header row found: [").append(bestRowText).append("]. ");
        }
        diag.append("Expected at least columns matching Symbol/Scrip name, Buy Value, and Sell Value (naming varies by broker).");
        throw new IllegalStateException(diag.toString());
    }

    /** Picks whichever of the first N rows has the most non-blank cells, as a best guess at "the header row that didn't match", to show the user what we actually saw. */
    private String describeBestGuessHeaderRow(Sheet sheet, DataFormatter formatter, int lastScanRow) {
        Row best = null;
        int bestNonBlank = 0;
        for (int r = 0; r <= lastScanRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            int nonBlank = 0;
            for (Cell cell : row) {
                if (!formatter.formatCellValue(cell).isBlank()) nonBlank++;
            }
            if (nonBlank > bestNonBlank) { bestNonBlank = nonBlank; best = row; }
        }
        if (best == null) return null;
        List<String> cells = new ArrayList<>();
        for (Cell cell : best) {
            String v = formatter.formatCellValue(cell).trim();
            if (!v.isBlank()) cells.add(v);
        }
        return String.join(" | ", cells);
    }

    private int findHeaderRowIndex(Sheet sheet, Map<String, Integer> columnIndex) {
        DataFormatter formatter = new DataFormatter();
        int lastScanRow = Math.min(sheet.getLastRowNum(), 20);
        for (int r = 0; r <= lastScanRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            Cell symbolCell = row.getCell(columnIndex.get("symbol"));
            if (symbolCell != null) {
                String value = formatter.formatCellValue(symbolCell).trim().toLowerCase();
                for (String key : symbolKeys()) {
                    if (value.contains(key)) return r;
                }
            }
        }
        return 0;
    }

    private void matchColumn(String cellValue, String[] keys, String fieldName, int columnIndex, Map<String, Integer> out) {
        if (out.containsKey(fieldName)) return;
        for (String key : keys) {
            if (cellValue.contains(key)) {
                out.put(fieldName, columnIndex);
                return;
            }
        }
    }

    private boolean isRowEffectivelyBlank(Row row, DataFormatter formatter) {
        for (Cell cell : row) {
            if (!formatter.formatCellValue(cell).isBlank()) return false;
        }
        return true;
    }

    private String readString(Row row, Integer colIdx, DataFormatter formatter) {
        if (colIdx == null) return null;
        Cell cell = row.getCell(colIdx);
        if (cell == null) return null;
        String v = formatter.formatCellValue(cell).trim();
        return v.isEmpty() ? null : v;
    }

    private BigDecimal readDecimal(Row row, Integer colIdx, DataFormatter formatter) {
        if (colIdx == null) return null;
        Cell cell = row.getCell(colIdx);
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC) {
                return BigDecimal.valueOf(cell.getNumericCellValue());
            }
            String raw = formatter.formatCellValue(cell).replace(",", "").replace("₹", "").trim();
            if (raw.isEmpty()) return null;
            return new BigDecimal(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private LocalDate readDate(Row row, Integer colIdx, DataFormatter formatter) {
        if (colIdx == null) return null;
        Cell cell = row.getCell(colIdx);
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate();
            }
            String raw = formatter.formatCellValue(cell).trim();
            return LocalDate.parse(raw, textDateFormat());
        } catch (Exception e) {
            return null;
        }
    }
}
