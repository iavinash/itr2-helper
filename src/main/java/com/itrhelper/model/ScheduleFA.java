package com.itrhelper.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Maps to ITR-2's "Schedule FA" -> Table A3 (Details of Foreign Equity and
 * Debt interest held). Only populated when ShareStatementParser flags
 * holdings as foreign (e.g. US-listed RSUs/ESOPs held via a foreign broker
 * / equity plan account).
 *
 * NOTE: Schedule FA reporting uses the *calendar year* ending 31 Dec, not
 * the financial year — this is a common filing mistake. Each entry below
 * carries its own period fields to make that explicit on the cheat sheet.
 */
public class ScheduleFA {

    public static class ForeignEquityHolding {
        private String entityName;
        private String countryName;
        private String countryCode;
        private String address;
        private LocalDate acquisitionDate;
        private BigDecimal numberOfShares;
        private BigDecimal initialInvestmentInr;   // "Total Investment (at cost) (in ₹)"
        private BigDecimal peakValueDuringYearInr; // peak value during the calendar year
        private BigDecimal closingBalanceInr;
        private BigDecimal grossProceedsFromSaleInr; // if any were sold during the year
        private boolean needsReview;
        private String reviewNote;

        // getters/setters
        public String getEntityName() { return entityName; }
        public void setEntityName(String entityName) { this.entityName = entityName; }
        public String getCountryName() { return countryName; }
        public void setCountryName(String countryName) { this.countryName = countryName; }
        public String getCountryCode() { return countryCode; }
        public void setCountryCode(String countryCode) { this.countryCode = countryCode; }
        public String getAddress() { return address; }
        public void setAddress(String address) { this.address = address; }
        public LocalDate getAcquisitionDate() { return acquisitionDate; }
        public void setAcquisitionDate(LocalDate acquisitionDate) { this.acquisitionDate = acquisitionDate; }
        public BigDecimal getNumberOfShares() { return numberOfShares; }
        public void setNumberOfShares(BigDecimal numberOfShares) { this.numberOfShares = numberOfShares; }
        public BigDecimal getInitialInvestmentInr() { return initialInvestmentInr; }
        public void setInitialInvestmentInr(BigDecimal initialInvestmentInr) { this.initialInvestmentInr = initialInvestmentInr; }
        public BigDecimal getPeakValueDuringYearInr() { return peakValueDuringYearInr; }
        public void setPeakValueDuringYearInr(BigDecimal peakValueDuringYearInr) { this.peakValueDuringYearInr = peakValueDuringYearInr; }
        public BigDecimal getClosingBalanceInr() { return closingBalanceInr; }
        public void setClosingBalanceInr(BigDecimal closingBalanceInr) { this.closingBalanceInr = closingBalanceInr; }
        public BigDecimal getGrossProceedsFromSaleInr() { return grossProceedsFromSaleInr; }
        public void setGrossProceedsFromSaleInr(BigDecimal grossProceedsFromSaleInr) { this.grossProceedsFromSaleInr = grossProceedsFromSaleInr; }
        public boolean isNeedsReview() { return needsReview; }
        public void setNeedsReview(boolean needsReview) { this.needsReview = needsReview; }
        public String getReviewNote() { return reviewNote; }
        public void setReviewNote(String reviewNote) { this.reviewNote = reviewNote; }
    }

    private List<ForeignEquityHolding> holdings = new ArrayList<>();
    private boolean applicable; // false => hide this schedule entirely on the dashboard

    public List<ForeignEquityHolding> getHoldings() { return holdings; }
    public void setHoldings(List<ForeignEquityHolding> holdings) { this.holdings = holdings; }
    public boolean isApplicable() { return applicable; }
    public void setApplicable(boolean applicable) { this.applicable = applicable; }
}
