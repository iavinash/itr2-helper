package com.itrhelper.exception;

/**
 * Thrown by any parser (Form16Parser, BrokerPlParser, ShareStatementParser)
 * when an uploaded document can't be read or doesn't match the expected
 * layout (e.g. a scanned/image-only PDF with no extractable text, or an
 * Excel export whose column headers don't match a recognised broker format).
 *
 * The controller catches this and returns a 422 with a field-level message
 * so the frontend can show "we couldn't read X, here's why" instead of a
 * generic 500.
 */
public class ParsingException extends RuntimeException {

    /** Which uploaded document this failure relates to, e.g. "Form 16". */
    private final String documentLabel;

    public ParsingException(String documentLabel, String message) {
        super(message);
        this.documentLabel = documentLabel;
    }

    public ParsingException(String documentLabel, String message, Throwable cause) {
        super(message, cause);
        this.documentLabel = documentLabel;
    }

    public String getDocumentLabel() {
        return documentLabel;
    }
}
