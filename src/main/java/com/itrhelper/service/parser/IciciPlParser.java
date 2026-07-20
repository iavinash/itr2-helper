package com.itrhelper.service.parser;

import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;

/**
 * Parses ICICI Direct's Capital Gains statement export (Portfolio ->
 * Capital Gains -> Download as Excel).
 *
 * ICICI Direct's export tends to label columns slightly differently from
 * Zerodha ("Scrip Name" instead of "Symbol", "Purchase Date"/"Purchase
 * Value" instead of "Buy Date"/"Buy Value") and prints dates as
 * dd/MM/yyyy rather than dd-MM-yyyy. Everything else (header-row
 * detection, row extraction, LTCG/STCG classification by holding period)
 * is shared with Zerodha via {@link AbstractExcelPlParser}.
 */
@Service
public class IciciPlParser extends AbstractExcelPlParser {

    @Override
    public String brokerName() {
        return "ICICI Direct";
    }

    @Override
    protected String[] sheetNameKeywords() {
        return new String[]{"capital gain", "equity", "p&l", "pnl"};
    }

    @Override
    protected String[] symbolKeys() {
        return new String[]{"scrip name", "scrip", "symbol", "security name"};
    }

    @Override
    protected String[] isinKeys() {
        return new String[]{"isin"};
    }

    @Override
    protected String[] qtyKeys() {
        return new String[]{"quantity", "qty"};
    }

    @Override
    protected String[] buyDateKeys() {
        return new String[]{"purchase date", "buy date"};
    }

    @Override
    protected String[] buyValueKeys() {
        return new String[]{"purchase value", "purchase amount", "buy value"};
    }

    @Override
    protected String[] sellDateKeys() {
        return new String[]{"sale date", "sell date"};
    }

    @Override
    protected String[] sellValueKeys() {
        return new String[]{"sale value", "sale amount", "sell value"};
    }

    @Override
    protected String[] profitKeys() {
        return new String[]{"profit/loss", "gain/loss", "profit", "p&l", "gain"};
    }

    @Override
    protected String[] fmvKeys() {
        return new String[]{"fair market value", "fmv", "31 jan 2018", "grandfathering"};
    }

    @Override
    protected DateTimeFormatter textDateFormat() {
        return DateTimeFormatter.ofPattern("dd/MM/yyyy");
    }
}
