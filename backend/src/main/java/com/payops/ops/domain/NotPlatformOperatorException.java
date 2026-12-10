package com.payops.ops.domain;

import com.payops.shared.domain.DomainException;

/** The caller holds OPS_MANAGE but does not belong to the platform operator organisation. */
public class NotPlatformOperatorException extends DomainException {

    public NotPlatformOperatorException() {
        super("NOT_PLATFORM_OPERATOR", "Only the platform operator organisation can manage the status page");
    }
}
