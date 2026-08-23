package com.mercatus.core;

import com.mercatus.core.money.MoneyMath;
import com.mercatus.core.service.EconomyException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MoneyMathTest {

    @Test
    void parsesWholeAndFractionalMajorUnits() {
        assertEquals(100L, MoneyMath.parse("1"));
        assertEquals(150L, MoneyMath.parse("1.5"));
        assertEquals(12345L, MoneyMath.parse("123.45"));
        assertEquals(5L, MoneyMath.parse("0.05"));
    }

    @Test
    void rejectsMalformedInput() {
        assertThrows(EconomyException.class, () -> MoneyMath.parse(""));
        assertThrows(EconomyException.class, () -> MoneyMath.parse(null));
        assertThrows(EconomyException.class, () -> MoneyMath.parse("1.234"));
        assertThrows(EconomyException.class, () -> MoneyMath.parse("-5"));
        assertThrows(EconomyException.class, () -> MoneyMath.parse("abc"));
        assertThrows(EconomyException.class, () -> MoneyMath.parse(".5"));
        assertThrows(EconomyException.class, () -> MoneyMath.parse("1."));
    }

    @Test
    void formatsMinorUnitsAsDecimal() {
        assertEquals("123.45", MoneyMath.toDecimalString(12345));
        assertEquals("5.05", MoneyMath.toDecimalString(505));
        assertEquals("0.00", MoneyMath.toDecimalString(0));
        assertEquals("1000.10", MoneyMath.toDecimalString(100010));
    }

    @Test
    void rejectsNonPositiveAndOversizedAmounts() {
        assertThrows(EconomyException.class, () -> MoneyMath.requireValidAmount(0));
        assertThrows(EconomyException.class, () -> MoneyMath.requireValidAmount(-1));
        assertThrows(EconomyException.class,
            () -> MoneyMath.requireValidAmount(MoneyMath.ABS_MAX_SINGLE_TX + 1));
        MoneyMath.requireValidAmount(MoneyMath.ABS_MAX_SINGLE_TX); // ceiling itself ok
    }

    @Test
    void checkedAddEnforcesCapAndOverflow() {
        assertEquals(300L, MoneyMath.checkedAdd(200L, 100L, 1_000_000L));
        assertThrows(EconomyException.class,
            () -> MoneyMath.checkedAdd(Long.MAX_VALUE - 1, 10, Long.MAX_VALUE));
        assertThrows(EconomyException.class,
            () -> MoneyMath.checkedAdd(900L, 200L, 1_000L));
    }

    @Test
    void checkedSubNeverAllowsNegative() {
        assertEquals(50L, MoneyMath.checkedSub(100L, 50L));
        EconomyException e = assertThrows(EconomyException.class,
            () -> MoneyMath.checkedSub(10L, 11L));
        assertEquals(EconomyException.Reason.INSUFFICIENT_FUNDS, e.reason());
    }
}
