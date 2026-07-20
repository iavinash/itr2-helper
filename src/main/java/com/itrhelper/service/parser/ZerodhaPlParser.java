package com.itrhelper.service.parser;

import com.itrhelper.exception.ParsingException;
import com.itrhelper.model.CapitalGainEntry;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Parses Zerodha's "Tax P&L" -> "Tradewise Exits" sheet (Console -> Reports -> Tax P&L
 * -> Download trade-wise tax P&L report for all segments).
 *
 * CRITICAL LAYOUT FACT: this is NOT one flat table. It's several stacked
 * sub-tables in the SAME sheet, one per segment, each introduced by its own
 * section-title row and its own repeated column-header row:
 *
 *   Equity - Short Term
 *   Symbol | ISIN | Entry Date | Exit Date | Quantity | Buy Value | Sell Value | Profit ...
 *   <data rows...>
 *
 *   Equity - Long Term
 *   Symbol | ISIN | Entry Date | Exit Date | Quantity | Buy Value | Sell Value | Profit ...
 *   <data rows...>
 *
 *   Equity - Buyback
 *   Non Equity
 *   Mutual Funds
 *   F&O
 *   Currency
 *   Commodity
 *   ...
 *
 * An earlier version of this parser treated the whole sheet as one table
 * with one header row — which meant every section-title row and every
 * repeated header row after the first got read AS IF it were a stock name
 * ("Symbol", "F&O", "NDRAUTO" appearing as spurious rows is the signature
 * of that bug). This version walks the sheet top to bottom tracking which
 * section it's currently inside, and re-detects the header row fresh at
 * the start of every section.
 *
 * SECTION HANDLING:
 *   - Equity - Short Term / Equity - Long Term: fed into Schedule CG 111A/112A
 *     directly, with long/short-term taken from the SECTION itself (not
 *     re-derived from dates) — the section heading is Zerodha's own
 *     classification and is more reliable than a date-diff guess.
 *   - Mutual Funds: included the same way, but flagged per-row since this
 *     section can mix equity-oriented and debt funds, which are taxed
 *     differently — the user needs to confirm each fund's type.
 *   - Equity - Buyback: NOT folded into normal STCG/LTCG. Since the Oct
 *     2024 Finance Act change, buyback proceeds are taxed as dividend
 *     income (Schedule OS) and the original cost becomes a capital loss —
 *     treatment also differs for buybacks before vs after 1-Oct-2024. Kept
 *     out of the totals and surfaced as its own flagged section instead.
 *   - Non Equity / F&O / Currency / Commodity: NOT capital gains under
 *     111A/112A at all (debt instruments have their own CG rules; F&O/
 *     Currency/Commodity are typically business income). These are
 *     skipped entirely with a single summary warning per section rather
 *     than parsed row-by-row — pulling them in here would misclassify
 *     them under the wrong ITR-2 schedule.
 */
@Service
public class ZerodhaPlParser implements BrokerPlParser {

    private static final DateTimeFormatter[] TEXT_DATE_FORMATS = {
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd"),
            DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("M/d/yyyy"),
            DateTimeFormatter.ofPattern("d-M-yyyy"),
    };

    private static final String[] SYMBOL_KEYS = {"symbol", "scrip", "security name"};
    private static final String[] ISIN_KEYS = {"isin"};
    private static final String[] QTY_KEYS = {"quantity", "qty"};
    private static final String[] BUY_DATE_KEYS = {"buy date", "entry date", "acquisition date"};
    private static final String[] BUY_VALUE_KEYS = {"buy value", "buy amount", "purchase value", "acquisition cost"};
    private static final String[] SELL_DATE_KEYS = {"sell date", "exit date", "sale date"};
    private static final String[] SELL_VALUE_KEYS = {"sell value", "sell amount", "sale value"};
    private static final String[] PROFIT_KEYS = {"realised p&l", "realized p&l", "profit", "p&l", "gain"};
    private static final String[] FMV_KEYS = {"fair market value", "fmv", "31 jan 2018", "grandfathering"};

    /** Section title (as it appears in column A) -> how we treat it. */
    private enum SectionType { STCG, LTCG, MUTUAL_FUND, BUYBACK, SKIP_WITH_WARNING }

    private static final Map<String, SectionType> KNOWN_SECTIONS = new LinkedHashMap<>();
    static {
        KNOWN_SECTIONS.put("equity - short term", SectionType.STCG);
        KNOWN_SECTIONS.put("equity short term", SectionType.STCG);
        KNOWN_SECTIONS.put("equity - long term", SectionType.LTCG);
        KNOWN_SECTIONS.put("equity long term", SectionType.LTCG);
        KNOWN_SECTIONS.put("equity - buyback", SectionType.BUYBACK);
        KNOWN_SECTIONS.put("mutual fund", SectionType.MUTUAL_FUND); // matches "Mutual Funds" too (contains-match)
        KNOWN_SECTIONS.put("non equity", SectionType.SKIP_WITH_WARNING);
        KNOWN_SECTIONS.put("f&o", SectionType.SKIP_WITH_WARNING);
        KNOWN_SECTIONS.put("f & o", SectionType.SKIP_WITH_WARNING);
        KNOWN_SECTIONS.put("currency", SectionType.SKIP_WITH_WARNING);
        KNOWN_SECTIONS.put("commodity", SectionType.SKIP_WITH_WARNING);
    }

    @Override
    public String brokerName() {
        return "Zerodha";
    }

    /** Populated during parse() so CheatSheetService can turn skipped/buyback sections into warnings without a second pass. */
    public static class ParseResult {
        public List<CapitalGainEntry> entries = new ArrayList<>();
        public List<CapitalGainEntry> buybackEntries = new ArrayList<>();
        public List<String> sectionWarnings = new ArrayList<>();
    }

    private ParseResult lastResult; // simple holder so the BrokerPlParser#parse(...) contract (List<CapitalGainEntry>) still works while exposing extra detail

    @Override
    public List<CapitalGainEntry> parse(MultipartFile file) {
        ParseResult result = parseDetailed(file);
        this.lastResult = result;
        return result.entries;
    }

    /** Use this from CheatSheetService instead of parse() to also get buyback entries and section-skip warnings. */
    public ParseResult parseDetailed(MultipartFile file) {
        ParseResult result = new ParseResult();

        try (InputStream is = file.getInputStream(); Workbook workbook = WorkbookFactory.create(is)) {
            Sheet sheet = findTradewiseExitsSheet(workbook);
            DataFormatter formatter = new DataFormatter();

            SectionType currentSection = null;
            String currentSectionLabel = null;
            Map<String, Integer> columnIndex = null;
            Map<String, Integer> skippedCounts = new LinkedHashMap<>();

            int lastRow = sheet.getLastRowNum();
            for (int r = 0; r <= lastRow; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isBlank(row, formatter)) continue;

                String firstCellText = formatter.formatCellValue(row.getCell(row.getFirstCellNum() < 0 ? 0 : row.getFirstCellNum())).trim();

                // 1) Is this row a section title?
                SectionType matchedSection = matchSectionTitle(firstCellText);
                if (matchedSection != null && looksLikeLoneLabelRow(row, formatter)) {
                    currentSection = matchedSection;
                    currentSectionLabel = firstCellText;
                    columnIndex = null; // force re-detection of the header row for this new section
                    continue;
                }

                // 2) Is this row a header row for the section we're in?
                Map<String, Integer> candidateHeader = tryMatchHeaderRow(row, formatter);
                if (candidateHeader != null) {
                    columnIndex = candidateHeader;
                    continue;
                }

                // 3) Otherwise, if we have an active section + header, treat as a data row.
                if (currentSection == null || columnIndex == null) continue; // preamble/summary rows before the first real section

                if (currentSection == SectionType.SKIP_WITH_WARNING) {
                    skippedCounts.merge(currentSectionLabel, 1, Integer::sum);
                    continue;
                }

                String symbol = get(row, columnIndex.get("symbol"), formatter);
                if (symbol == null || symbol.isBlank()) continue;

                CapitalGainEntry entry = buildEntry(row, columnIndex, formatter, symbol, currentSectionLabel);

                switch (currentSection) {
                    case STCG -> { entry.setLongTerm(false); result.entries.add(entry); }
                    case LTCG -> { entry.setLongTerm(true); result.entries.add(entry); }
                    case MUTUAL_FUND -> {
                        // Zerodha's own section already reflects realised holding-period treatment for
                        // equity MFs; still classify by holding period here as a best-effort default,
                        // and always flag for the equity-vs-debt-fund caveat in CheatSheetService.
                        boolean lt = entry.getAcquisitionDate() != null && entry.getSaleDate() != null
                                && Period.between(entry.getAcquisitionDate(), entry.getSaleDate()).toTotalMonths() >= 12;
                        entry.setLongTerm(lt);
                        result.entries.add(entry);
                    }
                    case BUYBACK -> result.buybackEntries.add(entry);
                    default -> { /* unreachable */ }
                }
            }

            for (Map.Entry<String, Integer> e : skippedCounts.entrySet()) {
                result.sectionWarnings.add("Zerodha: " + e.getValue() + " row(s) under section \"" + e.getKey()
                        + "\" were not included in Schedule CG 111A/112A totals — this segment is taxed under a different head/schedule and needs separate handling.");
            }

        } catch (IOException e) {
            throw new ParsingException("Zerodha P&L", "Could not open the file as an Excel workbook. Please re-download the Tax P&L report as .xlsx.", e);
        }

        if (result.entries.isEmpty() && result.buybackEntries.isEmpty()) {
            throw new ParsingException("Zerodha P&L", "Recognised the file but found no data rows under Equity - Short Term / Equity - Long Term / Mutual Funds sections. "
                    + "Double-check this is the \"Tradewise Exits\" sheet from Console's Tax P&L download.");
        }

        return result;
    }

    // --- section/header detection --------------------------------------------

    private Sheet findTradewiseExitsSheet(Workbook workbook) {
        for (Sheet s : workbook) {
            String name = s.getSheetName().toLowerCase();
            if (name.contains("tradewise exit") || name.contains("tradewise")) return s;
        }
        for (Sheet s : workbook) {
            String name = s.getSheetName().toLowerCase();
            if (name.contains("equity") || name.contains("p&l") || name.contains("pnl")) return s;
        }
        return workbook.getSheetAt(0);
    }

    private SectionType matchSectionTitle(String cellText) {
        if (cellText == null || cellText.isBlank()) return null;
        String c = cellText.toLowerCase().trim();
        for (Map.Entry<String, SectionType> e : KNOWN_SECTIONS.entrySet()) {
            if (c.equals(e.getKey()) || c.contains(e.getKey())) return e.getValue();
        }
        return null;
    }

    /** A section-title row in Zerodha's export has text in essentially one cell only (unlike a header or data row, which have many populated columns). */
    private boolean looksLikeLoneLabelRow(Row row, DataFormatter formatter) {
        int nonBlank = 0;
        for (Cell cell : row) {
            if (!formatter.formatCellValue(cell).isBlank()) nonBlank++;
            if (nonBlank > 2) return false;
        }
        return nonBlank >= 1;
    }

    private Map<String, Integer> tryMatchHeaderRow(Row row, DataFormatter formatter) {
        Map<String, Integer> candidate = new HashMap<>();
        for (Cell cell : row) {
            String value = formatter.formatCellValue(cell).trim().toLowerCase();
            if (value.isEmpty()) continue;
            matchColumn(value, SYMBOL_KEYS, "symbol", cell.getColumnIndex(), candidate);
            matchColumn(value, ISIN_KEYS, "isin", cell.getColumnIndex(), candidate);
            matchColumn(value, QTY_KEYS, "qty", cell.getColumnIndex(), candidate);
            matchColumn(value, BUY_DATE_KEYS, "buyDate", cell.getColumnIndex(), candidate);
            matchColumn(value, BUY_VALUE_KEYS, "buyValue", cell.getColumnIndex(), candidate);
            matchColumn(value, SELL_DATE_KEYS, "sellDate", cell.getColumnIndex(), candidate);
            matchColumn(value, SELL_VALUE_KEYS, "sellValue", cell.getColumnIndex(), candidate);
            matchColumn(value, PROFIT_KEYS, "profit", cell.getColumnIndex(), candidate);
            matchColumn(value, FMV_KEYS, "fmv", cell.getColumnIndex(), candidate);
        }
        boolean isHeader = candidate.containsKey("symbol") && candidate.containsKey("buyValue") && candidate.containsKey("sellValue");
        return isHeader ? candidate : null;
    }

    private void matchColumn(String cellValue, String[] keys, String fieldName, int columnIndex, Map<String, Integer> out) {
        if (out.containsKey(fieldName)) return;
        for (String key : keys) {
            if (cellValue.contains(key)) { out.put(fieldName, columnIndex); return; }
        }
    }

    private CapitalGainEntry buildEntry(Row row, Map<String, Integer> columnIndex, DataFormatter formatter, String symbol, String sectionLabel) {
        CapitalGainEntry entry = new CapitalGainEntry();
        entry.setBroker(brokerName());
        entry.setSegment(sectionLabel);
        entry.setSecurityName(symbol);
        entry.setIsin(get(row, columnIndex.get("isin"), formatter));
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
        return entry;
    }

    // --- cell-level helpers ----------------------------------------------------

    private boolean isBlank(Row row, DataFormatter formatter) {
        for (Cell cell : row) {
            if (!formatter.formatCellValue(cell).isBlank()) return false;
        }
        return true;
    }

    private String get(Row row, Integer colIdx, DataFormatter formatter) {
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
            CellType type = cell.getCellType();
            if (type == CellType.FORMULA) {
                type = cell.getCachedFormulaResultType();
            }

            // Case 1: a genuine Excel date-formatted numeric cell.
            if (type == CellType.NUMERIC) {
                if (DateUtil.isCellDateFormatted(cell)) {
                    return cell.getLocalDateTimeCellValue().toLocalDate();
                }
                // Some exports store dates as plain numeric serials without the cell
                // being flagged as date-formatted. A plausible Excel date serial for
                // any date from ~2000 to ~2035 falls roughly between 36526 and 50000 —
                // outside that range it's far more likely to be a real quantity/price,
                // so we only treat it as a date inside that band.
                double raw = cell.getNumericCellValue();
                if (raw >= 36526 && raw <= 50000) {
                    return DateUtil.getLocalDateTime(raw).toLocalDate();
                }
                return null;
            }

            // Case 2: text cell — try every known format before giving up.
            String raw = formatter.formatCellValue(cell).trim();
            if (raw.isEmpty()) return null;
            for (DateTimeFormatter fmt : TEXT_DATE_FORMATS) {
                try {
                    return LocalDate.parse(raw, fmt);
                } catch (Exception ignored) {
                    // try next format
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
