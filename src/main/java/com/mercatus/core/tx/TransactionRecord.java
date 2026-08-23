package com.mercatus.core.tx;

import java.util.List;
import java.util.UUID;

/**
 * Successful outcome of an economy operation. Failures throw
 * {@link com.mercatus.core.service.EconomyException} instead.
 *
 * @param groupId            ledger group id covering all legs of the operation
 * @param entryIds           ids of every journal entry written
 * @param affectedAccounts   accounts whose balance changed
 */
public record TransactionRecord(long groupId, List<Long> entryIds, List<UUID> affectedAccounts) {
}
