package com.itrhelper.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One sold lot/scrip, normalised from either the Zerodha or ICICI Direct
 * P&L export. This is the row-level unit that:
 *   - gets summed into Section A (STCG 111A) / Section B (LTCG 112A) totals
 *   - gets bucketed into a {@link QuarterlyBreakdown} period
 *   - feeds the itemised Schedule 112A table (ISIN-level LTCG-with-grandfathering)
 */
public class CapitalGainEntry {

    private String isin;
    private String securityName;
    private String broker;              // "Zerodha" or "ICICI Direct" — kept for the source note
    private LocalDate acquisitionDate;
    private LocalDate saleDate;
    private BigDecimal quantity;
    private BigDecimal acquisitionCost;
    private BigDecimal saleValue;
    private BigDecimal gain;             // saleValue - acquisitionCost (before 112A grandfathering adjustment)

    /** FMV as on 31-Jan-2018, needed to compute the grandfathered cost of acquisition for 112A. Often not present in broker exports — flagged for manual entry if null. */
    private BigDecimal fairMarketValue31Jan2018;

    private boolean longTerm;            // true => LTCG (112A), false => STCG (111A)

    private String segment;              // e.g. "Equity - Short Term", "Mutual Funds" — which section of the broker's export this row came from

    public CapitalGainEntry() {
    }

    // --- getters / setters ---
    public String getIsin() { return isin; }
    public void setIsin(String isin) { this.isin = isin; }
    public String getSecurityName() { return securityName; }
    public void setSecurityName(String securityName) { this.securityName = securityName; }
    public String getBroker() { return broker; }
    public void setBroker(String broker) { this.broker = broker; }
    public LocalDate getAcquisitionDate() { return acquisitionDate; }
    public void setAcquisitionDate(LocalDate acquisitionDate) { this.acquisitionDate = acquisitionDate; }
    public LocalDate getSaleDate() { return saleDate; }
    public void setSaleDate(LocalDate saleDate) { this.saleDate = saleDate; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal quantity) { this.quantity = quantity; }
    public BigDecimal getAcquisitionCost() { return acquisitionCost; }
    public void setAcquisitionCost(BigDecimal acquisitionCost) { this.acquisitionCost = acquisitionCost; }
    public BigDecimal getSaleValue() { return saleValue; }
    public void setSaleValue(BigDecimal saleValue) { this.saleValue = saleValue; }
    public BigDecimal getGain() { return gain; }
    public void setGain(BigDecimal gain) { this.gain = gain; }
    public BigDecimal getFairMarketValue31Jan2018() { return fairMarketValue31Jan2018; }
    public void setFairMarketValue31Jan2018(BigDecimal fairMarketValue31Jan2018) { this.fairMarketValue31Jan2018 = fairMarketValue31Jan2018; }
    public boolean isLongTerm() { return longTerm; }
    public void setLongTerm(boolean longTerm) { this.longTerm = longTerm; }
    public String getSegment() { return segment; }
    public void setSegment(String segment) { this.segment = segment; }
}
