package dev.jasoncheng.orderbook;

public enum TimeInForce {
    /** Good till cancel: match what you can, rest the remainder. */
    GTC,
    /** Immediate or cancel: match what you can, cancel the remainder. */
    IOC,
    /** Fill or kill: fill the whole quantity right now or do nothing at all. */
    FOK
}
