package com.payops.aml.application.port.output;

/** Posts a goAML report to the FIU endpoint configured by the platform operator. */
public interface GoAmlGateway {

    boolean configured();

    Result submit(String credential, byte[] reportXml, String entityReference);

    /** @param fiuReference the FIU's report id when its answer carries one */
    record Result(boolean success, Integer httpStatus, String fiuReference, String responseExcerpt) {
    }
}
