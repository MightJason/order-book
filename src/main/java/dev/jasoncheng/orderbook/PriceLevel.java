package dev.jasoncheng.orderbook;

/**
 * All resting orders at one price, oldest first. Implemented as an intrusive
 * doubly linked list so removing an order from the middle doesn't need a scan.
 * Total quantity is kept up to date so snapshots don't have to walk the queue.
 */
final class PriceLevel {
    final long price;
    Order head;
    Order tail;
    long totalQuantity;
    int orderCount;

    PriceLevel(long price) {
        this.price = price;
    }

    void append(Order order) {
        order.level = this;
        order.prev = tail;
        order.next = null;
        if (tail == null) {
            head = order;
        } else {
            tail.next = order;
        }
        tail = order;
        totalQuantity += order.remaining;
        orderCount++;
    }

    void remove(Order order) {
        if (order.prev == null) {
            head = order.next;
        } else {
            order.prev.next = order.next;
        }
        if (order.next == null) {
            tail = order.prev;
        } else {
            order.next.prev = order.prev;
        }
        totalQuantity -= order.remaining;
        orderCount--;
        order.prev = null;
        order.next = null;
        order.level = null;
    }

    /** Takes quantity off an order without changing its place in the queue. */
    void reduce(Order order, long quantity) {
        order.remaining -= quantity;
        totalQuantity -= quantity;
    }

    boolean isEmpty() {
        return head == null;
    }
}
