package com.mercatus.persist.json;

import com.google.gson.annotations.SerializedName;
import com.mercatus.core.account.Account;
import com.mercatus.persist.memory.InMemoryAccountRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JSON file-backed account store: {@code accounts.json} keyed by UUID string.
 * Whole-map load at startup, whole-map atomic save on flush.
 */
public class JsonAccountRepository extends InMemoryAccountRepository {

    /** Gson-mapped persistence shape; decoupled from Account's internals. */
    static final class StoredAccount {
        @SerializedName("name") String name;
        @SerializedName("balanceCents") long balanceCents;
        @SerializedName("createdAtEpochMs") long createdAtEpochMs;
        @SerializedName("updatedAtEpochMs") long updatedAtEpochMs;
        @SerializedName("version") long version;
    }

    private final Path file;

    public JsonAccountRepository(Path file) {
        this.file = file;
    }

    @Override
    public void load() {
        accounts.clear();
        if (!Files.exists(file)) {
            return;
        }
        String json;
        try {
            json = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        if (json.isBlank()) {
            return;
        }
        Map<String, StoredAccount> raw = JsonStore.GSON.fromJson(
            json, new com.google.gson.reflect.TypeToken<Map<String, StoredAccount>>() { }.getType());
        if (raw == null) {
            return;
        }
        for (Map.Entry<String, StoredAccount> en : raw.entrySet()) {
            UUID id = UUID.fromString(en.getKey());
            StoredAccount s = en.getValue();
            Account acc = new Account();
            acc.restore(id, s.name, s.balanceCents, s.createdAtEpochMs, s.updatedAtEpochMs, s.version);
            accounts.put(id, acc);
        }
    }

    @Override
    public void saveAll() {
        Map<String, StoredAccount> out = new LinkedHashMap<>();
        synchronized (accounts) {
            for (Map.Entry<UUID, Account> en : accounts.entrySet()) {
                Account a = en.getValue();
                StoredAccount s = new StoredAccount();
                s.name = a.name();
                s.balanceCents = a.balanceCents();
                s.createdAtEpochMs = a.createdAtEpochMs();
                s.updatedAtEpochMs = a.updatedAtEpochMs();
                s.version = a.version();
                out.put(en.getKey().toString(), s);
            }
        }
        JsonStore.writeAtomic(file, JsonStore.GSON.toJson(out));
    }
}
