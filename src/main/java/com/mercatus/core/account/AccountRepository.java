package com.mercatus.core.account;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage boundary for wallets. Implementations must be safe to call from the
 * server thread only (the same single-thread contract as EconomyService).
 */
public interface AccountRepository {

    /** Loads persisted state. Called once at startup before any mutation. */
    void load();

    /** Persists current state atomically. Must leave old state intact on failure. */
    void saveAll();

    Optional<Account> find(UUID id);

    /** Creates an empty account (balance 0) or returns the existing one. */
    Account getOrCreate(UUID id, String name, long now);

    Collection<Account> all();

    int count();
}
