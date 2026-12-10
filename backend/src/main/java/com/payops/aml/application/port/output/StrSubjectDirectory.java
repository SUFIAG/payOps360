package com.payops.aml.application.port.output;

import com.payops.aml.domain.StrSubject;

import java.util.Optional;

/** Identity of the reported customer (KYC module). */
public interface StrSubjectDirectory {

    Optional<StrSubject> find(long organizationId, String customerRef);
}
