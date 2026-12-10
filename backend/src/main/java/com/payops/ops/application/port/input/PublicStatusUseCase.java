package com.payops.ops.application.port.input;

import com.payops.ops.domain.PlatformStatus;

/** The public platform status page. No caller identity: everything returned here is public. */
public interface PublicStatusUseCase {

    /** Current status, served from a short cache (about 30 seconds) so traffic cannot load the platform. */
    PlatformStatus current();
}
