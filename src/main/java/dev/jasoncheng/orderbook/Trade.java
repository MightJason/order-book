package dev.jasoncheng.orderbook;

/**
 * One fill between an incoming (taker) order and a resting (maker) order.
 * The price is always the maker's price.
 */
public record Trade(long tradeId, long takerOrderId, long makerOrderId, Side takerSide,
                    long price, long quantity) {

    public long buyOrderId() {
        return takerSide == Side.BUY ? takerOrderId : makerOrderId;
    }

    public long sellOrderId() {
        return takerSide == Side.SELL ? takerOrderId : makerOrderId;
    }
}
