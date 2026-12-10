package com.payops.kyc.application.port.output;

import java.util.List;

/** Name screening against the loaded sanctions and PEP lists (screening module). */
public interface KycScreening {

    Result screen(String name, String country);

    record Result(boolean listsLoaded, boolean countryHighRisk, List<String> sanctionsMatches,
                  List<String> pepMatches) {
    }
}
