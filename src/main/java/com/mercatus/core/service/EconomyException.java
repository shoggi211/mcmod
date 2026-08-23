package com.mercatus.core.service;

/**
 * Raised for every rejected economy operation. Carries a machine-readable
 * reason so callers (commands, future GUI) can react without parsing strings.
 */
public class EconomyException extends RuntimeException {

    public enum Reason {
        NON_POSITIVE_AMOUNT,
        INVALID_AMOUNT,
        AMOUNT_TOO_LARGE,
        INSUFFICIENT_FUNDS,
        CAP_EXCEEDED,
        OVERFLOW,
        SELF_TRANSFER,
        UNKNOWN_ACCOUNT,
        UNKNOWN_GOOD,
        INSUFFICIENT_POOL,
        RATE_LIMITED,
        SHOP_NOT_FOUND,
        SHOP_WRONG_MODE,
        SHOP_NOT_OWNER,
        SHOP_STORAGE_FULL,
        INSUFFICIENT_ITEMS,
        INSUFFICIENT_SPACE,
        ORDER_NOT_FOUND,
        ORDER_WRONG_SIDE,
        DUPLICATE_IDEMPOTENCY_KEY
    }

    private final Reason reason;

    public EconomyException(Reason reason, String detail) {
        super(reason + ": " + detail);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
