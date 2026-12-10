package com.payops.ops.application.port.output;

import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.StatusComponent;

import java.util.List;

public interface ComponentOverrideRepository {

    List<ComponentOverride> findAll();

    void upsert(ComponentOverride override);

    boolean delete(StatusComponent component);
}
