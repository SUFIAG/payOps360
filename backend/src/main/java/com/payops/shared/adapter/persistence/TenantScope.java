package com.payops.shared.adapter.persistence;

/**
 * Which rows the current thread's database connections may see under PostgreSQL row-level
 * security (see migration V9).
 * <ul>
 *     <li>{@link #tenant(long)}: one organisation. Set for authenticated API requests.</li>
 *     <li>{@link #none()}: no tenant rows at all. Set for API requests before (or without)
 *         authentication, so a code path that forgets its tenant reads nothing.</li>
 *     <li>{@link #system()}: every row. Background jobs and the sign-in flows, which work across
 *         tenants by design. Threads that never set a scope (schedulers, workers) get this.</li>
 * </ul>
 * The scope is read when a connection is taken from the pool, i.e. at transaction start.
 */
public final class TenantScope {

    record Scope(Long organizationId, boolean bypass) {
    }

    private static final Scope SYSTEM = new Scope(null, true);
    private static final Scope NONE = new Scope(null, false);
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private TenantScope() {
    }

    public static void tenant(long organizationId) {
        CURRENT.set(new Scope(organizationId, false));
    }

    public static void none() {
        CURRENT.set(NONE);
    }

    public static void system() {
        CURRENT.set(SYSTEM);
    }

    public static void clear() {
        CURRENT.remove();
    }

    static Scope current() {
        Scope scope = CURRENT.get();
        return scope == null ? SYSTEM : scope;
    }
}
