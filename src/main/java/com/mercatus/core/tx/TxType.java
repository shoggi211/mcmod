package com.mercatus.core.tx;

/**
 * Classification of a transaction. Categories matter for auditing:
 * GRANT_* / MARKET_SALE create money (sources); *_TAKE / FEE / TAX destroy
 * money (sinks); TRANSFER moves money without changing total supply.
 */
public enum TxType {
    /** Initial wallet grant when a player is first seen. */
    STARTING_GRANT,
    /** Player-to-player payment. */
    PAYMENT,
    /** Operator-granted currency (source). */
    ADMIN_GRANT,
    /** Operator-removed currency (sink). */
    ADMIN_TAKE,
    /** Generic deposit from a configured income source. */
    DEPOSIT,
    /** Generic withdrawal into an explicit sink. */
    WITHDRAWAL,
    /** Fee charged by the system (sink). */
    FEE,
    /** Tax collected by the system (sink). */
    TAX,
    /** One-time license/permit charge (sink). */
    LICENSE,
    /** Payout for selling goods to the market (source). */
    MARKET_SALE,
    /** Charge for buying goods from the market. */
    MARKET_PURCHASE,
    /** Currency locked when placing a buy order (sink until refunded/traded). */
    ORDER_ESCROW,
    /** Refund of unfilled buy-order escrow (source). */
    ORDER_REFUND,
    /** Payout received for filling a buy order (source, from escrow). */
    ORDER_PAYOUT,
    /** Payment exchanged when a sell order is filled (transfer). */
    ORDER_TRADE,
    /** Shop revenue received (transfer-like; shop phase). */
    SHOP_REVENUE,
    /** Shop purchase paid (transfer-like; shop phase). */
    SHOP_PURCHASE,
    /** Generic player-to-player or system-to-player movement of existing money. */
    TRANSFER
}
