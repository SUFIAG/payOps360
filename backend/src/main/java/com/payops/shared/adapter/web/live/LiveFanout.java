package com.payops.shared.adapter.web.live;

/** Carries a live event to every instance that may hold a stream of the tenant. */
interface LiveFanout {

    void broadcast(long organizationId, String type, String json);
}
