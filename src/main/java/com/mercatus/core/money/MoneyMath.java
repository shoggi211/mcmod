package com.mercatus.core.money;

import com.mercatus.core.service.EconomyException;

/**
 * Safe monetary arithmetic over signed long minor units ("cents").
 * Floating point is never used for currency anywhere in this mod.
 *
 * All operations are range-checked BEFORE mutating anything; violations throw
 * {@link EconomyException} instead of silently overflowing.
 */
public final class MoneyMath {

    /** Absolute ceiling for any single balance, in minor units. */
    public static final long ABS_MAX_BALANCE = 9_000_000_000_000_000L;
    /** Absolute ceiling for any single transaction, in minor units. */
    public static final long ABS_MAX_SINGLE_TX = 1_000_000_000_000_000L;

    /** Minor units per major unit. Fixed scale keeps arithmetic exact. */
    public static final int SCALE = 100;

    private MoneyMath() {
    }

    /** Converts whole major units to minor units with ceiling checks. */
    public static long fromMajor(long major) {
        return checkedScale(major, 0);
    }

    /**
     * Parses a decimal string like {@code "123", "123.4", "123.45"} into minor
     * units. Rejects more than 2 fractional digits, signs other than plain
     * digits, and values beyond ceilings.
     */
    public static long parse(String input) {
        if (input == null || input.isEmpty()) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, "empty amount");
        }
        String s = input.trim();
        int dot = s.indexOf('.');
        long major;
        int fracDigits;
        long frac;
        if (dot >= 0) {
            String majPart = s.substring(0, dot);
            String fracPart = s.substring(dot + 1);
            if (majPart.isEmpty() || fracPart.isEmpty() || fracPart.length() > 2) {
                throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, s);
            }
            major = parseDigits(majPart);
            fracDigits = fracPart.length();
            frac = parseDigits(fracPart);
            for (int i = fracDigits; i < 2; i++) {
                frac *= 10;
            }
        } else {
            major = parseDigits(s);
            frac = 0;
        }
        return checkedScale(major, frac);
    }

    /** Renders minor units as a decimal string (no symbol), e.g. 12345 -> "123.45". */
    public static String toDecimalString(long cents) {
        requireNonNegative(cents);
        long major = cents / SCALE;
        int frac = (int) (cents % SCALE);
        StringBuilder sb = new StringBuilder(16).append(major).append('.');
        if (frac < 10) {
            sb.append('0');
        }
        return sb.append(frac).toString();
    }

    public static void requireValidAmount(long cents) {
        if (cents <= 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT,
                "amount must be positive, got " + cents);
        }
        if (cents > ABS_MAX_SINGLE_TX) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE,
                "amount exceeds absolute transaction ceiling");
        }
    }

    public static void requireNonNegative(long cents) {
        if (cents < 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT,
                "amount must be >= 0, got " + cents);
        }
    }

    /** Adds {@code delta} to {@code balance}, enforcing the given cap and overflow. */
    public static long checkedAdd(long balance, long delta, long cap) {
        long result;
        try {
            result = Math.addExact(balance, delta);
        } catch (ArithmeticException e) {
            throw new EconomyException(EconomyException.Reason.OVERFLOW, "balance addition overflow");
        }
        if (result > cap) {
            throw new EconomyException(EconomyException.Reason.CAP_EXCEEDED,
                "resulting balance exceeds cap " + cap);
        }
        return result;
    }

    /** Subtracts {@code delta} from {@code balance}, rejecting any negative result. */
    public static long checkedSub(long balance, long delta) {
        if (delta <= 0) {
            throw new EconomyException(EconomyException.Reason.NON_POSITIVE_AMOUNT,
                "delta must be positive, got " + delta);
        }
        long result;
        try {
            result = Math.subtractExact(balance, delta);
        } catch (ArithmeticException e) {
            throw new EconomyException(EconomyException.Reason.OVERFLOW,
                "balance subtraction overflow");
        }
        if (result < 0) {
            throw new EconomyException(EconomyException.Reason.INSUFFICIENT_FUNDS,
                "insufficient funds: have " + balance + ", need " + delta);
        }
        return result;
    }

    private static long parseDigits(String digits) {
        long v;
        try {
            v = Long.parseLong(digits);
        } catch (NumberFormatException e) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, digits);
        }
        if (v < 0) {
            throw new EconomyException(EconomyException.Reason.INVALID_AMOUNT, digits);
        }
        return v;
    }

    private static long checkedScale(long major, long frac) {
        if (major > ABS_MAX_SINGLE_TX / SCALE) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE, "major part too large");
        }
        long cents = Math.multiplyExact(major, SCALE);
        cents = Math.addExact(cents, frac);
        if (cents > ABS_MAX_SINGLE_TX) {
            throw new EconomyException(EconomyException.Reason.AMOUNT_TOO_LARGE, "amount too large");
        }
        return cents;
    }
}
