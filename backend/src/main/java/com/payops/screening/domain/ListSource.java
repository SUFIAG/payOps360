package com.payops.screening.domain;

/** Where a sanctions entry or a screening hit comes from. */
public enum ListSource {
    /** US Treasury OFAC Specially Designated Nationals list. */
    OFAC_SDN,
    /** UN Security Council consolidated sanctions list. */
    UN_CONSOLIDATED,
    /** Politically exposed persons (licensed feed, optional). A match means enhanced due diligence, not a ban. */
    PEP,
    /** Configured high-risk (embargoed) country; only used for hits, never for list entries. */
    COUNTRY;

    public boolean isList() {
        return this != COUNTRY;
    }
}
