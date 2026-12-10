package com.payops.aml.application.port.output;

import java.time.Instant;

/** The global monitoring watermark: a keyset cursor over payments. */
public interface AmlScanState {

    Cursor load();

    /** Advances the cursor; never moves it backwards. */
    void advance(Cursor cursor, int scanned, int alerts, Instant ranAt);

    record Cursor(Instant at, long id) {
    }
}
