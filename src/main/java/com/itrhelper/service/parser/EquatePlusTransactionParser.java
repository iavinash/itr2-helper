package com.itrhelper.service.parser;

import com.itrhelper.exception.ParsingException;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses EquatePlus's (Computershare) "Completed transactions" .xlsx export
 * — a TRANSACTION LEDGER, not a point-in-time holdings snapshot. This is a
 * fundamentally different document shape from {@link ShareStatementParser}
 * (which expects "one row per current grant with a cost basis"), so it's
 * a dedicated parser rather than shoehorned into that one.
 *
 * CONFIRMED REAL LAYOUT (from an actual export): two metadata rows ("User
 * ID", "As of date"), a blank row, then a header row with these exact
 * columns, then one row per transaction:
 *
 *   Order reference | Date | Order type | Quantity | Status | Execution price |
 *   Instrument | Product type | Strike price / cost basis | Taxes withheld |
 *   Fees | Net proceeds | Net units | Foreign exchange currency |
 *   Foreign exchange rate | Net proceeds after foreign exchange
 *
 * Two order types matter for Schedule FA:
 *   - "Sell-to-cover": an RSU vesting event where some shares are
 *     auto-sold to cover withholding tax and the remainder ("Net units")
 *     land in the account. Quantity = shares sold; Net units = shares
 *     retained. Total shares that vested = Quantity + Net units.
 *   - "Dividend": dividend paid on the shares held at that point.
 *     Quantity here means something different — it's the SHARE COUNT the
 *     dividend was calculated on (i.e. holding size at record date), and
 *     Execution price is the per-share dividend rate; Net proceeds =
 *     Quantity x Execution price = total dividend amount.
 *
 * DIVIDEND REINVESTMENT: this export has no separate "Purchase"/"DRIP"
 * transaction type, but reinvestment is still detectable: each dividend
 * row's own Quantity (the running share count) grows between events by
 * more than the known vesting additions — the leftover is attributable to
 * the previous dividend being reinvested into fractional shares. See
 * {@link com.itrhelper.service.CheatSheetService} for how this is used.
 */
@Service
public class EquatePlusTransactionParser {

    public enum OrderType { SELL_TO_COVER, DIVIDEND, OTHER }

    public static class Transaction {
        public String orderReference;
        public LocalDate date;
        public OrderType orderType;
        public String orderTypeRaw;
        public BigDecimal quantity;
        public String status;
        public BigDecimal executionPrice;
        public String instrument;
        public String productType;
        public BigDecimal taxesWithheld;
        public BigDecimal fees;
        public BigDecimal netProceeds;
        public BigDecimal netUnits;
        public String fxCurrency;
        public BigDecimal fxRate;
    }

    private static final String[] REQUIRED_HEADERS = {"order reference", "date", "order type", "quantity"};

    /** Quick check so CheatSheetService can route to this parser vs. the generic ShareStatementParser without throwing. */
    public boolean looksLikeEquatePlusExport(MultipartFile file) {
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (!filename.endsWith(".xlsx") && !filename.endsWith(".xls")) return false;
        try (InputStream is = file.getInputStream(); Workbook workbook = WorkbookFactory.create(is)) {
            return findHeaderRowIndex(workbook.getSheetAt(0)) >= 0;
        } catch (Exception e) {
            return false;
        }
    }

    public List<Transaction> parse(MultipartFile file) {
        List<Transaction> transactions = new ArrayList<>();
        try (InputStream is = file.getInputStream(); Workbook workbook = WorkbookFactory.create(is)) {
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();

            int headerRowIdx = findHeaderRowIndex(sheet);
            if (headerRowIdx < 0) {
                throw new ParsingException("Share Statement (EquatePlus)", "Expected an EquatePlus 'Completed transactions' export with an Order reference/Date/Order type/Quantity header row.");
            }
            Map<String, Integer> col = mapColumns(sheet.getRow(headerRowIdx), formatter);

            for (int r = headerRowIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String orderRef = getString(row, col.get("order reference"), formatter);
                if (orderRef == null || orderRef.isBlank()) continue;

                Transaction t = new Transaction();
                t.orderReference = orderRef;
                t.date = getDate(row, col.get("date"), formatter);
                t.orderTypeRaw = getString(row, col.get("order type"), formatter);
                t.orderType = classifyOrderType(t.orderTypeRaw);
                t.quantity = getDecimal(row, col.get("quantity"), formatter);
                t.status = getString(row, col.get("status"), formatter);
                t.executionPrice = getDecimal(row, col.get("execution price"), formatter);
                t.instrument = getString(row, col.get("instrument"), formatter);
                t.productType = getString(row, col.get("product type"), formatter);
                t.taxesWithheld = getDecimal(row, col.get("taxes withheld"), formatter);
                t.fees = getDecimal(row, col.get("fees"), formatter);
                t.netProceeds = getDecimal(row, col.get("net proceeds"), formatter);
                t.netUnits = getDecimal(row, col.get("net units"), formatter);
                t.fxCurrency = getString(row, col.get("foreign exchange currency"), formatter);
                t.fxRate = getDecimal(row, col.get("foreign exchange rate"), formatter);

                transactions.add(t);
            }
        } catch (IOException e) {
            throw new ParsingException("Share Statement (EquatePlus)", "Could not open the file as an Excel workbook.", e);
        }

        if (transactions.isEmpty()) {
            throw new ParsingException("Share Statement (EquatePlus)", "Recognised the EquatePlus format but found no transaction rows.");
        }
        return transactions;
    }

    private OrderType classifyOrderType(String raw) {
        if (raw == null) return OrderType.OTHER;
        String r = raw.toLowerCase();
        if (r.contains("sell-to-cover") || r.contains("sell to cover")) return OrderType.SELL_TO_COVER;
        if (r.contains("dividend")) return OrderType.DIVIDEND;
        return OrderType.OTHER;
    }

    private int findHeaderRowIndex(Sheet sheet) {
        DataFormatter formatter = new DataFormatter();
        int lastScan = Math.min(sheet.getLastRowNum(), 15);
        for (int r = 0; r <= lastScan; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            int matched = 0;
            for (Cell cell : row) {
                String v = formatter.formatCellValue(cell).trim().toLowerCase();
                for (String required : REQUIRED_HEADERS) {
                    if (v.equals(required)) { matched++; break; }
                }
            }
            if (matched == REQUIRED_HEADERS.length) return r;
        }
        return -1;
    }

    private Map<String, Integer> mapColumns(Row headerRow, DataFormatter formatter) {
        Map<String, Integer> map = new HashMap<>();
        for (Cell cell : headerRow) {
            String v = formatter.formatCellValue(cell).trim().toLowerCase();
            if (!v.isEmpty()) map.put(v, cell.getColumnIndex());
        }
        return map;
    }

    private String getString(Row row, Integer idx, DataFormatter formatter) {
        if (idx == null) return null;
        Cell cell = row.getCell(idx);
        if (cell == null) return null;
        String v = formatter.formatCellValue(cell).trim();
        return v.isEmpty() ? null : v;
    }

    private BigDecimal getDecimal(Row row, Integer idx, DataFormatter formatter) {
        if (idx == null) return null;
        Cell cell = row.getCell(idx);
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC) return BigDecimal.valueOf(cell.getNumericCellValue());
            String raw = formatter.formatCellValue(cell).replace(",", "").trim();
            if (raw.isEmpty() || raw.equals("-")) return null;
            return new BigDecimal(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private LocalDate getDate(Row row, Integer idx, DataFormatter formatter) {
        if (idx == null) return null;
        Cell cell = row.getCell(idx);
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                return cell.getLocalDateTimeCellValue().toLocalDate();
            }
        } catch (Exception ignored) { }
        return null;
    }
}
