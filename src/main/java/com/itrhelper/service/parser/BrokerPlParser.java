package com.itrhelper.service.parser;

import com.itrhelper.model.CapitalGainEntry;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * Common contract for any broker P&L parser (Zerodha, ICICI Direct, and any
 * future broker added later). CheatSheetService talks to this interface only,
 * so adding a new broker means writing one new implementation, no controller
 * or mapping-logic changes.
 */
public interface BrokerPlParser {

    /** Human-readable broker name, used in CapitalGainEntry.broker and in source notes. */
    String brokerName();

    /**
     * Parses a P&L export (Excel .xlsx typically; some brokers also export
     * PDF) into a normalised list of sold lots. Each entry is already
     * classified longTerm=true/false based on holding period (>365 days
     * for equity = LTCG u/s 112A, else STCG u/s 111A) — see the concrete
     * implementations for exactly how that's derived from each broker's
     * own column layout.
     */
    List<CapitalGainEntry> parse(MultipartFile file);
}
