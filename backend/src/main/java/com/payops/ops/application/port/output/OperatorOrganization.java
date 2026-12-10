package com.payops.ops.application.port.output;

import java.util.OptionalLong;

/** The organisation that runs the platform (configuration {@code payops.ops.operator-organization-id}). */
public interface OperatorOrganization {

    /** Empty when none is configured: then nobody can manage the status page. */
    OptionalLong id();
}
