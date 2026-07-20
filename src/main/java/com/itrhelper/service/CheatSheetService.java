package com.itrhelper.service;

import com.itrhelper.model.*;
import com.itrhelper.service.parser.EquatePlusTransactionParser;
import com.itrhelper.service.parser.Form16Parser;
import com.itrhelper.service.parser.IciciPlParser;
import com.itrhelper.service.parser.ShareStatementParser;
import com.itrhelper.service.parser.ZerodhaPlParser;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The mapping engine: takes whichever documents the user uploaded, runs
 * them through the relevant parser(s), and assembles the final
 * {@link ItrCheatSheet}. This is the ONLY class that should contain
 * tax-schedule mapping logic — parsers only extract raw numbers, they
 * don't know anything about ITR-2 field references.
 *
 * All schedule-level thresholds/rates referenced here (₹50,000 standard
 * deduction, ₹50 lakh Schedule AL threshold, 12-month LTCG holding period
 * for listed equity, statutory 5-period breakdown dates) are current as
 * of AY 2025-26 — if slabs/thresholds change in a future Finance Act,
 * update the constants at the top of this class, not the parsers.
 */
@Service
public class CheatSheetService {

    // --- statutory constants (see class javadoc) ----------------------------
    private static final BigDecimal SCHEDULE_AL_THRESHOLD = new BigDecimal("5000000"); // ₹50 lakh

    private final Form16Parser form16Parser;
    private final ZerodhaPlParser zerodhaPlParser;
    private final IciciPlParser iciciPlParser;
    private final ShareStatementParser shareStatementParser;
    private final EquatePlusTransactionParser equatePlusTransactionParser;

    public CheatSheetService(Form16Parser form16Parser,
                              ZerodhaPlParser zerodhaPlParser,
                              IciciPlParser iciciPlParser,
                              ShareStatementParser shareStatementParser,
                              EquatePlusTransactionParser equatePlusTransactionParser) {
        this.form16Parser = form16Parser;
        this.zerodhaPlParser = zerodhaPlParser;
        this.iciciPlParser = iciciPlParser;
        this.shareStatementParser = shareStatementParser;
        this.equatePlusTransactionParser = equatePlusTransactionParser;
    }

    public ItrCheatSheet generate(String assessmentYear,
                                   @Nullable MultipartFile form16File,
                                   @Nullable MultipartFile zerodhaFile,
                                   @Nullable MultipartFile iciciFile,
                                   @Nullable MultipartFile shareStatementFile) {

        ItrCheatSheet sheet = new ItrCheatSheet();
        sheet.setAssessmentYear(assessmentYear);

        BigDecimal netSalary = BigDecimal.ZERO;
        if (form16File != null && !form16File.isEmpty()) {
            netSalary = mapSalary(sheet, form16File);
        }

        List<CapitalGainEntry> allGains = new ArrayList<>();
        List<CapitalGainEntry> buybackEntries = new ArrayList<>();
        if (zerodhaFile != null && !zerodhaFile.isEmpty()) {
            ZerodhaPlParser.ParseResult zerodhaResult = zerodhaPlParser.parseDetailed(zerodhaFile);
            allGains.addAll(zerodhaResult.entries);
            buybackEntries.addAll(zerodhaResult.buybackEntries);
            sheet.getWarnings().addAll(zerodhaResult.sectionWarnings);
        }
        if (iciciFile != null && !iciciFile.isEmpty()) {
            allGains.addAll(iciciPlParser.parse(iciciFile));
        }
        BigDecimal totalCapitalGains = BigDecimal.ZERO;
        if (!allGains.isEmpty()) {
            totalCapitalGains = mapCapitalGains(sheet, allGains);
        }
        if (!buybackEntries.isEmpty()) {
            mapBuybackEntries(sheet, buybackEntries);
        }

        BigDecimal movableAssetValue = BigDecimal.ZERO;
        if (shareStatementFile != null && !shareStatementFile.isEmpty()) {
            if (equatePlusTransactionParser.looksLikeEquatePlusExport(shareStatementFile)) {
                movableAssetValue = mapEquatePlusTransactions(sheet, shareStatementFile, assessmentYear);
            } else {
                movableAssetValue = mapShareStatement(sheet, shareStatementFile);
            }
        }

        // Schedule AL is only mandatory once total income (a proxy here: net
        // salary + total capital gains — excludes other heads not sourced from
        // these documents) crosses ₹50 lakh. We compute the same proxy to
        // decide whether to surface the schedule at all.
        BigDecimal totalIncomeProxy = netSalary.add(totalCapitalGains);
        sheet.getScheduleAL().setApplicable(totalIncomeProxy.compareTo(SCHEDULE_AL_THRESHOLD) > 0);
        if (sheet.getScheduleAL().isApplicable() && movableAssetValue.compareTo(BigDecimal.ZERO) > 0) {
            sheet.getScheduleAL().getMovableAssetLines().add(new CheatSheetLine(
                    "Schedule AL - Sl 6",
                    "Shares and securities (movable asset)",
                    movableAssetValue,
                    "Cost of acquisition of unsold company share grants from the uploaded share statement. Verify against year-end market value if the schedule requires FMV rather than cost."
            ));
        } else if (!sheet.getScheduleAL().isApplicable()) {
            sheet.getWarnings().add("Schedule AL not required this year — total income proxy (₹" + totalIncomeProxy + ") is below the ₹50 lakh threshold. Note: this proxy only includes Salary + Capital Gains from the uploaded documents, not other income heads — re-check if you have significant income elsewhere.");
        }

        return sheet;
    }

    // --- Schedule Salary + Schedule TDS1 -------------------------------------

    private BigDecimal mapSalary(ItrCheatSheet sheet, MultipartFile form16File) {
        Form16Parser.Form16Data data = form16Parser.parse(form16File);
        ScheduleSalary salary = sheet.getScheduleSalary();

        addOrFlag(salary.getLines(), "17(1)", "Salary as per section 17(1)", data.grossSalary17_1,
                "Form 16, Part B — Gross Salary");

        if (data.grossPerquisites17_2 != null && data.grossPerquisites17_2.compareTo(BigDecimal.ZERO) > 0) {
            salary.getLines().add(new CheatSheetLine("17(2)", "Value of perquisites u/s 17(2)", data.grossPerquisites17_2,
                    "Form 16, Part B — perquisites total (includes RSU/ESOP/stock-option vesting perquisite, if any). Enter as its OWN line in Schedule Salary — it's separate from 17(1), not part of it. If your Form 16's perquisite breakup table lists RSU/stock-option vesting, note the FMV used there: it becomes the cost of acquisition for those shares when you eventually sell them (relevant to Schedule CG / Schedule FA on this same return in later years)."));
        }

        addOrFlag(salary.getLines(), "Sec 10", "Less: Allowances exempt u/s 10", data.exemptAllowances10,
                "Form 16, Part B — exemption total");
        addOrFlag(salary.getLines(), "16(ia)", "Standard deduction u/s 16(ia)", data.standardDeduction16ia,
                "Statutory flat deduction (₹50,000) unless Form 16 states otherwise");

        BigDecimal gross = nz(data.grossSalary17_1).add(nz(data.grossPerquisites17_2));
        BigDecimal exempt = nz(data.exemptAllowances10);
        BigDecimal stdDeduction = nz(data.standardDeduction16ia);
        BigDecimal netSalary = gross.subtract(exempt).subtract(stdDeduction).max(BigDecimal.ZERO);
        salary.setNetSalary(netSalary);

        salary.getLines().add(new CheatSheetLine("B3", "Income chargeable under the head 'Salaries'", netSalary,
                "(Salary u/s 17(1) + Perquisites u/s 17(2)) - Exempt Allowances - Standard Deduction"));

        if (data.deduction80C != null) {
            salary.getLines().add(new CheatSheetLine("80C", "Deduction u/s 80C (Schedule VI-A)", data.deduction80C,
                    "Form 16, Part B — Chapter VI-A deductions reported by employer. Cross-check against your own investment proofs; employer figures can be incomplete if you submitted proofs late."));
        }
        if (data.deduction80D != null) {
            salary.getLines().add(new CheatSheetLine("80D", "Deduction u/s 80D (Schedule VI-A)", data.deduction80D,
                    "Form 16, Part B — health insurance premium reported by employer"));
        }

        ScheduleTDS tds = sheet.getScheduleTDS();
        if (data.totalTdsDeducted != null) {
            String note = "Form 16, Part A — total TDS deducted by " +
                    (data.employerName != null ? data.employerName : "employer") +
                    (data.employerTan != null ? " (TAN: " + data.employerTan + ")" : "");
            tds.getTds1Lines().add(new CheatSheetLine("TDS1", "Tax deducted at source (Salary)", data.totalTdsDeducted, note));
        } else {
            tds.getTds1Lines().add(CheatSheetLine.flagged("TDS1", "Tax deducted at source (Salary)",
                    "Could not read TDS figure from Form 16 — cross-check with Form 26AS / AIS and enter manually."));
        }

        for (String missing : data.missingFields.keySet()) {
            sheet.getWarnings().add("Form 16: could not confidently locate '" + missing + "' — please verify that field manually against the PDF.");
        }

        return netSalary;
    }

    private void addOrFlag(List<CheatSheetLine> lines, String ref, String label, BigDecimal amount, String sourceNote) {
        if (amount != null) {
            lines.add(new CheatSheetLine(ref, label, amount, sourceNote));
        } else {
            lines.add(CheatSheetLine.flagged(ref, label, "Not found in Form 16 — please check the PDF and enter manually."));
        }
    }

    // --- Schedule CG ---------------------------------------------------------

    private BigDecimal mapCapitalGains(ItrCheatSheet sheet, List<CapitalGainEntry> allGains) {
        ScheduleCG cg = sheet.getScheduleCG();

        BigDecimal stcgTotal = BigDecimal.ZERO;
        BigDecimal ltcgTotal = BigDecimal.ZERO;

        for (CapitalGainEntry entry : allGains) {
            BigDecimal gain = nz(entry.getGain());
            if (entry.isLongTerm()) {
                ltcgTotal = ltcgTotal.add(gain);
                cg.getScripWise112A().add(entry);
            } else {
                stcgTotal = stcgTotal.add(gain);
            }
            if (entry.getAcquisitionDate() == null || entry.getSaleDate() == null) {
                boolean classificationIsReliable = "Zerodha".equals(entry.getBroker())
                        && entry.getSegment() != null
                        && (entry.getSegment().toLowerCase().contains("short term") || entry.getSegment().toLowerCase().contains("long term"));
                if (classificationIsReliable) {
                    sheet.getWarnings().add("Capital gains: " + entry.getSecurityName() + " (" + entry.getBroker() + ", " + entry.getSegment()
                            + ") is missing a buy or sell date in the export — STCG/LTCG classification is still correct (taken from the broker's own section), but the missing date(s) may affect the Schedule 112A itemised table. Verify manually.");
                } else {
                    sheet.getWarnings().add("Capital gains: " + entry.getSecurityName() + " (" + entry.getBroker()
                            + ") is missing a buy or sell date — LTCG/STCG classification for this row defaulted to STCG. Please verify manually.");
                }
            }
            if ("Zerodha".equals(entry.getBroker()) && entry.getSegment() != null && entry.getSegment().toLowerCase().contains("mutual fund")) {
                sheet.getWarnings().add("Capital gains: " + entry.getSecurityName() + " is from Zerodha's Mutual Funds section — confirm whether this is an equity-oriented or debt fund, since the two are taxed differently (debt funds don't get the 111A/112A treatment applied here).");
            }
        }

        cg.setTotalStcg(stcgTotal);
        cg.setTotalLtcg(ltcgTotal);

        cg.getSectionA_stcg111A().add(new CheatSheetLine("Sec A - Sl 1a", "STCG on equity/equity MF (STT paid) u/s 111A",
                stcgTotal, "Sum of realised gains on all lots held ≤ 12 months, across Zerodha + ICICI Direct"));

        cg.getSectionB_ltcg112A().add(new CheatSheetLine("Sec B - Sl 1a", "LTCG on equity/equity MF (STT paid) u/s 112A",
                ltcgTotal, "Sum of realised gains on all lots held > 12 months, across Zerodha + ICICI Direct. NOTE: figures here are pre-grandfathering; see itemised Schedule 112A rows for the FMV-adjusted cost basis where available."));

        boolean anyMissingFmv = allGains.stream().anyMatch(e -> e.isLongTerm() && e.getFairMarketValue31Jan2018() == null);
        if (anyMissingFmv) {
            sheet.getWarnings().add("Some LTCG lots don't include Fair Market Value as on 31-Jan-2018 in the broker export — the grandfathering benefit under Sec 112A hasn't been applied for those rows, which may overstate your taxable LTCG. Check the ISIN-wise 112A table and look up FMV via the BSE/NSE 31-Jan-2018 price list if needed.");
        }

        cg.setQuarterlyBreakdown(buildQuarterlyBreakdown(allGains));

        return stcgTotal.add(ltcgTotal);
    }

    /**
     * Buyback proceeds are deliberately kept OUT of the normal STCG/LTCG
     * totals above. Since the Finance (No. 2) Act 2024 change effective
     * 1-Oct-2024, share buybacks are taxed as deemed dividend (Schedule OS)
     * in the shareholder's hands, with the original cost of acquisition
     * becoming a capital loss instead of netting against sale proceeds —
     * and transactions before that date follow the OLD capital-gains
     * treatment instead. Silently netting these into 111A/112A would be
     * wrong for anyone with a buyback in this FY, so each one is surfaced
     * on its own with the date-dependent rule spelled out.
     */
    private void mapBuybackEntries(ItrCheatSheet sheet, List<CapitalGainEntry> buybackEntries) {
        LocalDate ruleChangeDate = LocalDate.of(2024, 10, 1);
        for (CapitalGainEntry entry : buybackEntries) {
            boolean afterRuleChange = entry.getSaleDate() != null && !entry.getSaleDate().isBefore(ruleChangeDate);
            String guidance = entry.getSaleDate() == null
                    ? "Sale/buyback date is missing, so it's unclear whether the pre- or post-1-Oct-2024 rule applies — check the export and treat accordingly."
                    : afterRuleChange
                        ? "Buyback on/after 1-Oct-2024: proceeds are taxed as deemed dividend under Schedule OS (Income from Other Sources), and the original cost of acquisition (₹" + nz(entry.getAcquisitionCost()) + ") becomes a capital loss you can report separately in Schedule CG, not netted against the buyback proceeds."
                        : "Buyback before 1-Oct-2024: taxed under the OLD rule — treat as a normal capital gain/loss (sale value ₹" + nz(entry.getSaleValue()) + " vs cost ₹" + nz(entry.getAcquisitionCost()) + "), same as any other equity sale.";
            sheet.getWarnings().add("Buyback: " + entry.getSecurityName() + " (Zerodha, Equity - Buyback) excluded from the STCG/LTCG totals above. " + guidance);
        }
    }

    /**
     * Buckets every gain by SALE date into ITR-2's five statutory periods.
     * These period boundaries are fixed by the ITR utility itself (not
     * calendar quarters) and are the same every assessment year:
     *   16-Mar(prev FY) .. 15-Jun, 16-Jun .. 15-Sep, 16-Sep .. 15-Dec,
     *   16-Dec .. 15-Mar, 16-Mar .. 31-Mar
     * We infer the FY from the most common sale-year seen in the data.
     */
    private List<QuarterlyBreakdown> buildQuarterlyBreakdown(List<CapitalGainEntry> allGains) {
        int fyStartYear = allGains.stream()
                .map(CapitalGainEntry::getSaleDate)
                .filter(java.util.Objects::nonNull)
                .map(d -> d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1)
                .collect(java.util.stream.Collectors.groupingBy(y -> y, java.util.stream.Collectors.counting()))
                .entrySet().stream()
                .max(Comparator.comparingLong(java.util.Map.Entry::getValue))
                .map(java.util.Map.Entry::getKey)
                .orElse(LocalDate.now().getYear() - 1);

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        LocalDate[][] periods = {
                {LocalDate.of(fyStartYear, 4, 1), LocalDate.of(fyStartYear, 6, 15)},
                {LocalDate.of(fyStartYear, 6, 16), LocalDate.of(fyStartYear, 9, 15)},
                {LocalDate.of(fyStartYear, 9, 16), LocalDate.of(fyStartYear, 12, 15)},
                {LocalDate.of(fyStartYear, 12, 16), LocalDate.of(fyStartYear + 1, 3, 15)},
                {LocalDate.of(fyStartYear + 1, 3, 16), LocalDate.of(fyStartYear + 1, 3, 31)},
        };

        List<QuarterlyBreakdown> breakdown = new ArrayList<>();
        for (LocalDate[] period : periods) {
            breakdown.add(new QuarterlyBreakdown(period[0].format(fmt) + " to " + period[1].format(fmt)));
        }

        for (CapitalGainEntry entry : allGains) {
            if (entry.getSaleDate() == null) continue;
            for (int i = 0; i < periods.length; i++) {
                if (!entry.getSaleDate().isBefore(periods[i][0]) && !entry.getSaleDate().isAfter(periods[i][1])) {
                    QuarterlyBreakdown qb = breakdown.get(i);
                    if (entry.isLongTerm()) {
                        qb.setLtcgAmount(qb.getLtcgAmount().add(nz(entry.getGain())));
                    } else {
                        qb.setStcgAmount(qb.getStcgAmount().add(nz(entry.getGain())));
                    }
                    break;
                }
            }
        }
        return breakdown;
    }

    // --- Schedule FA (+ contributes to Schedule AL) --------------------------

    private BigDecimal mapShareStatement(ItrCheatSheet sheet, MultipartFile shareStatementFile) {
        List<ShareStatementParser.ShareGrant> grants = shareStatementParser.parse(shareStatementFile);
        ScheduleFA fa = sheet.getScheduleFA();
        BigDecimal totalMovableAssetValue = BigDecimal.ZERO;
        for (ShareStatementParser.ShareGrant grant : grants) {
            totalMovableAssetValue = totalMovableAssetValue.add(nz(grant.costOfAcquisition));
            if (!grant.foreign) continue;
            fa.setApplicable(true);
            fa.getHoldings().add(buildForeignHolding(grant));
        }
        if (fa.isApplicable()) {
            sheet.getWarnings().add("Schedule FA holdings detected. Remember Schedule FA reports on a CALENDAR year (1 Jan - 31 Dec), not the financial year - the peak/closing values must be for that calendar year, not the FY.");
        }
        return totalMovableAssetValue;
    }

    /**
     * Builds one Schedule FA row from a parsed grant. Cost, peak value, and
     * closing value are handled independently because each can be present
     * or missing on its own depending on what the source statement includes
     * -- a missing peak value doesn't mean cost is untrustworthy too.
     * Foreign-currency figures are never auto-converted (see class javadoc);
     * each gets its own flagged instruction naming the exact SBI TT rate/date
     * to apply, per Rule 115.
     */
    private ScheduleFA.ForeignEquityHolding buildForeignHolding(ShareStatementParser.ShareGrant grant) {
        ScheduleFA.ForeignEquityHolding holding = new ScheduleFA.ForeignEquityHolding();
        holding.setEntityName(grant.entityName);
        holding.setCountryName(grant.country);
        holding.setCountryCode(guessCountryCode(grant.country));
        holding.setAcquisitionDate(grant.acquisitionDate);
        holding.setNumberOfShares(grant.numberOfShares);

        boolean isForeignCurrency = grant.currency != null && !"INR".equals(grant.currency);
        List<String> reviewPoints = new ArrayList<>();

        if (grant.costOfAcquisition != null) {
            if (isForeignCurrency) {
                holding.setNeedsReview(true);
                reviewPoints.add("Cost: " + grant.currency + " " + grant.costOfAcquisition
                        + " - convert using the SBI TT buying rate on " + (grant.acquisitionDate != null ? grant.acquisitionDate : "the acquisition date") + ".");
            } else {
                holding.setInitialInvestmentInr(grant.costOfAcquisition);
            }
        }

        if (grant.peakValue != null) {
            if (isForeignCurrency) {
                holding.setNeedsReview(true);
                reviewPoints.add("Peak value: " + grant.currency + " " + grant.peakValue
                        + " - convert using the SBI TT buying rate as on 31-Dec of the relevant calendar year.");
            } else {
                holding.setPeakValueDuringYearInr(grant.peakValue);
            }
        } else {
            holding.setNeedsReview(true);
            reviewPoints.add("Peak value during the calendar year wasn't in the statement - check your equity plan portal's month-by-month balances (or its own 'tax year summary' export, if it offers one) for the highest value between 1 Jan and 31 Dec, then convert to INR at that date's SBI TT rate.");
        }

        if (grant.closingValue != null) {
            if (isForeignCurrency) {
                holding.setNeedsReview(true);
                reviewPoints.add("Closing value: " + grant.currency + " " + grant.closingValue
                        + " - convert using the SBI TT buying rate as on 31-Dec.");
            } else {
                holding.setClosingBalanceInr(grant.closingValue);
            }
        } else {
            holding.setNeedsReview(true);
            reviewPoints.add("Closing value as on 31-Dec wasn't in the statement - pull the balance as of that date from your portal.");
        }

        holding.setReviewNote(String.join(" ", reviewPoints));
        return holding;
    }

    /**
     * Aggregates an EquatePlus transaction ledger into ONE Schedule FA holding
     * for the calendar year relevant to the selected assessment year.
     *
     * WHY ONLY ONE CALENDAR YEAR: Schedule FA reports the CALENDAR year (Jan-Dec),
     * not the financial year — and specifically, for AY "YYYY-YY+1" (FY starting
     * April YYYY-1... i.e. the FY immediately preceding the AY), the relevant
     * calendar year is (first 4 digits of the AY) - 1. E.g. AY "2025-26" -> FY
     * 2024-25 -> Schedule FA calendar year 2024. Transactions from OTHER calendar
     * years in the file are intentionally excluded from this year's schedule
     * (they belong to a different year's return) but are surfaced as a warning
     * so nothing gets silently lost track of across years.
     *
     * ENTITY GROUPING: equity plans sometimes label the same underlying stock
     * differently depending on transaction type (e.g. a plan-specific name for
     * vesting transactions vs. the formal listed-company name for dividends).
     * This method treats all distinct instrument names found in the file as
     * ONE holding, but does NOT assert which one is the "real" company name —
     * see {@link #deriveEntityName} — that's surfaced to the user as an
     * assumption to verify, never asserted as fact, since a generic tool has
     * no way to independently confirm a specific person's employer/stock.
     *
     * DIVIDEND REINVESTMENT: since this ledger has no distinct "Purchase"/DRIP
     * transaction, reinvestment is inferred by walking transactions in date
     * order and tracking a running share balance: each Sell-to-cover adds its
     * Net units; each Dividend's OWN stated Quantity (the share count it was
     * calculated on) is compared against the running balance — any surplus is
     * attributed to the previous dividend having been reinvested, and folded
     * into the running balance going forward.
     */
    private BigDecimal mapEquatePlusTransactions(ItrCheatSheet sheet, MultipartFile file, String assessmentYear) {
        List<EquatePlusTransactionParser.Transaction> allTx = equatePlusTransactionParser.parse(file);
        allTx.sort(Comparator.comparing(t -> t.date != null ? t.date : LocalDate.MIN));

        int calendarYear = scheduleFaCalendarYearFor(assessmentYear);

        // Running balance walk across the WHOLE ledger (not just the target year) so
        // that the share count entering the target year already reflects prior vesting
        // + inferred reinvestment, not just what happened to fall inside this one year.
        BigDecimal runningShares = BigDecimal.ZERO;
        BigDecimal yearDividendIncomeGbp = BigDecimal.ZERO;
        BigDecimal yearVestingSharesAdded = BigDecimal.ZERO;
        BigDecimal yearVestingCostGbp = BigDecimal.ZERO;
        LocalDate firstVestingDateInYear = null;
        int inferredReinvestmentEvents = 0;
        java.util.Map<Integer, Integer> otherYearTxCounts = new java.util.TreeMap<>();
        java.util.LinkedHashSet<String> distinctInstruments = new java.util.LinkedHashSet<>();

        for (EquatePlusTransactionParser.Transaction t : allTx) {
            if (t.date == null) {
                sheet.getWarnings().add("EquatePlus: a transaction (" + t.orderReference + ") has no readable date and was skipped entirely — check it manually against the portal.");
                continue;
            }
            if (t.instrument != null && !t.instrument.isBlank()) distinctInstruments.add(t.instrument.trim());
            int txYear = t.date.getYear();
            boolean inTargetYear = txYear == calendarYear;
            if (!inTargetYear) otherYearTxCounts.merge(txYear, 1, Integer::sum);

            if (t.orderType == EquatePlusTransactionParser.OrderType.SELL_TO_COVER) {
                BigDecimal netUnits = nz(t.netUnits);
                runningShares = runningShares.add(netUnits);
                if (inTargetYear) {
                    yearVestingSharesAdded = yearVestingSharesAdded.add(netUnits);
                    BigDecimal totalVested = nz(t.quantity).add(netUnits); // assumption: Quantity(sold) + Net units(retained) = total vested
                    yearVestingCostGbp = yearVestingCostGbp.add(totalVested.multiply(nz(t.executionPrice)));
                    if (firstVestingDateInYear == null) firstVestingDateInYear = t.date;
                }
            } else if (t.orderType == EquatePlusTransactionParser.OrderType.DIVIDEND) {
                BigDecimal statedBasis = nz(t.quantity);
                if (statedBasis.compareTo(runningShares) > 0) {
                    inferredReinvestmentEvents++; // the gap vs our running total = previous dividend reinvested
                }
                runningShares = statedBasis; // EquatePlus's own figure is more reliable than our running estimate — resync to it
                if (inTargetYear) {
                    yearDividendIncomeGbp = yearDividendIncomeGbp.add(nz(t.netProceeds));
                }
            }
        }

        if (yearVestingSharesAdded.compareTo(BigDecimal.ZERO) == 0 && yearDividendIncomeGbp.compareTo(BigDecimal.ZERO) == 0) {
            sheet.getWarnings().add("EquatePlus: no transactions found for calendar year " + calendarYear
                    + " (the year Schedule FA needs for AY " + assessmentYear + "). Nothing was added to Schedule FA from this file.");
        } else {
            ScheduleFA fa = sheet.getScheduleFA();
            fa.setApplicable(true);

            ScheduleFA.ForeignEquityHolding holding = new ScheduleFA.ForeignEquityHolding();
            holding.setEntityName(deriveEntityName(distinctInstruments));
            holding.setCountryName("(country not stated in this file — verify against your grant/offer letter)");
            holding.setCountryCode("— (verify Schedule FA country code once entity/country is confirmed)");
            holding.setAcquisitionDate(firstVestingDateInYear);
            holding.setNumberOfShares(runningShares); // running balance AS OF the last transaction processed, not necessarily 31-Dec of the target year
            holding.setNeedsReview(true);

            List<String> notes = new ArrayList<>();
            if (distinctInstruments.size() > 1) {
                notes.add("This file uses " + distinctInstruments.size() + " different instrument names (" + String.join(", ", distinctInstruments)
                        + ") that were treated as ONE underlying holding — verify that's correct (equity plans sometimes label the same stock differently depending on transaction type, but this is an assumption, not a confirmed fact from the data).");
            }
            if (yearVestingSharesAdded.compareTo(BigDecimal.ZERO) > 0) {
                notes.add("Vesting this calendar year added " + yearVestingSharesAdded + " shares, cost basis (Quantity+Net units) x execution price = "
                        + yearVestingCostGbp + " in the transaction currency — convert to INR using the SBI TT buying rate on the vesting date(s).");
            }
            if (yearDividendIncomeGbp.compareTo(BigDecimal.ZERO) > 0) {
                notes.add("Dividend income this calendar year: " + yearDividendIncomeGbp
                        + " (transaction currency) — report as foreign dividend income (Schedule OS / Schedule FSI) in addition to Schedule FA, and convert to INR at the SBI TT buying rate for each dividend date.");
            }
            if (inferredReinvestmentEvents > 0) {
                notes.add("Dividend reinvestment detected (the running share count grows between dividend dates by more than known vesting alone) — the closing/peak share count below already reflects that, but the exact reinvestment DATE and PRICE aren't in this export; if you need those precisely, check EquatePlus's Holdings or year-end statement.");
            }
            notes.add("Peak value during the calendar year isn't derivable from a transaction list (would need a full price history) — check your EquatePlus Holdings/valuation statement for the actual peak, or estimate using (share count at each point) x (the underlying share's price on that date).");
            holding.setReviewNote(String.join(" ", notes));

            fa.getHoldings().add(holding);
            sheet.getWarnings().add("Schedule FA (EquatePlus): holding built for calendar year " + calendarYear + " only, matching AY " + assessmentYear + ". Re-upload this same file when filing future years' returns to get the correct calendar year for each.");
        }

        for (java.util.Map.Entry<Integer, Integer> e : otherYearTxCounts.entrySet()) {
            String targetAy = ayForCalendarYear(e.getKey());
            sheet.getWarnings().add("EquatePlus: " + e.getValue() + " transaction(s) found for calendar year " + e.getKey()
                    + " were NOT included here — they belong to the AY " + targetAy + " return, not this one (AY " + assessmentYear + ").");
        }

        return BigDecimal.ZERO; // EquatePlus holdings aren't folded into the generic Schedule AL movable-asset total; the values here are GBP, not INR, and need FX conversion first
    }

    /** AY "2025-26" -> FY 2024-25 -> Schedule FA calendar year 2024 (see method javadoc above for the reasoning). */
    private int scheduleFaCalendarYearFor(String assessmentYear) {
        try {
            return Integer.parseInt(assessmentYear.split("-")[0]) - 1;
        } catch (Exception e) {
            return LocalDate.now().getYear() - 1; // fallback if assessmentYear is malformed
        }
    }

    private String ayForCalendarYear(int calendarYear) {
        int fyStart = calendarYear + 1;
        return fyStart + "-" + String.valueOf((fyStart + 1) % 100);
    }

    /**
     * Picks a best-guess entity name from whatever instrument names actually
     * appear in the uploaded file — NEVER a hardcoded company, since this
     * method has to work for any user's equity plan, not just one person's.
     * Heuristic: prefer the longest distinct name (plan-internal labels like
     * "LTI Shares" or "RSU Award" tend to be short and generic; the formal
     * listed-company share name tends to be longer and more descriptive) —
     * but this is only ever a starting guess, always paired with a review
     * note listing every distinct name found so the user can confirm it.
     */
    private String deriveEntityName(java.util.LinkedHashSet<String> distinctInstruments) {
        if (distinctInstruments.isEmpty()) return "(entity name not found in file — verify manually)";
        if (distinctInstruments.size() == 1) return distinctInstruments.iterator().next();
        return distinctInstruments.stream().max(Comparator.comparingInt(String::length)).orElse(distinctInstruments.iterator().next())
                + " (best guess — see review note)";
    }

    private String guessCountryCode(String country) {
        String c = country.toLowerCase();
        if (c.contains("usa") || c.contains("united states") || c.contains("delaware") || c.contains("california")) return "2 (USA)";
        if (c.contains("uk") || c.contains("united kingdom")) return "102 (UK)";
        if (c.contains("singapore")) return "159 (Singapore)";
        if (c.contains("ireland")) return "83 (Ireland)";
        return "— (verify code in Schedule FA country list)";
    }

    private BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }
}
