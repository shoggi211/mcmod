package com.mercatus.persist.memory;

import com.mercatus.core.account.Account;
import com.mercatus.core.account.AccountRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Simple volatile map store. Used by tests and as a fallback backend. */
public class InMemoryAccountRepository implements AccountRepository {

    protected final Map<UUID, Account> accounts = new HashMap<>();

    @Override
    public void load() {
        // nothing to load
    }

    @Override
    public void saveAll() {
        // nothing to save
    }

    @Override
    public Optional<Account> find(UUID id) {
        return Optional.ofNullable(accounts.get(id));
    }

    @Override
    public Account getOrCreate(UUID id, String name, long now) {
        return accounts.computeIfAbsent(id, uuid -> new Account(uuid, name, 0L, now));
    }

    @Override
    public Collection<Account> all() {
        return new ArrayList<>(accounts.values());
    }

    @Override
    public int count() {
        return accounts.size();
    }
}
