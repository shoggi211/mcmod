package com.mercatus.core.stats;

import com.mercatus.core.account.Account;
import com.mercatus.core.tx.LedgerEntry;

import java.util.Collection;
import java.util.List;

/**
 * Pure CSV builders for admin data export. Kept in core so the escaping and
 * column contracts are unit-testable without Minecraft.
 */
public final class CsvExport {

    private CsvExport() {
    }

    public static String accounts(Collection<Account> accounts) {
        StringBuilder sb = new StringBuilder("uuid,name,balance_major,created_at,updated_at\n");
        for (Account a : accounts) {
            sb.append(a.id()).append(',')
                .append(csv(a.name())).append(',')
                .append(a.balanceCents() / 100).append(',')
                .append(a.createdAtEpochMs()).append(',')
                .append(a.updatedAtEpochMs()).append('\n');
        }
        return sb.toString();
    }

    public static String ledger(List<LedgerEntry> entries) {
        StringBuilder sb = new StringBuilder(
            "id,timestamp,type,flow,primary,counterparty,amount_minor,resulting_balance_minor,group_id,memo\n");
        for (LedgerEntry e : entries) {
            sb.append(e.id()).append(',')
                .append(e.timestampEpochMs()).append(',')
                .append(e.type()).append(',')
                .append(e.flow()).append(',')
                .append(e.primary()).append(',')
                .append(e.counterparty() == null ? "" : e.counterparty()).append(',')
                .append(e.amountCents()).append(',')
                .append(e.resultingBalanceCents()).append(',')
                .append(e.groupId()).append(',')
                .append(csv(e.memo())).append('\n');
        }
        return sb.toString();
    }

    /** RFC-4180-style field escaping: quote when needed, double inner quotes. */
    static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")
                || value.contains("\r")) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}
