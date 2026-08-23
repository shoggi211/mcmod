package com.mercatus.core.tx;

/**
 * Direction of a ledger entry relative to its primary account.
 * Global conservation invariant:
 *   sum(CREDIT.amount) - sum(DEBIT.amount) == sum(all account balances)
 */
public enum TxFlow {
    CREDIT,
    DEBIT
}
