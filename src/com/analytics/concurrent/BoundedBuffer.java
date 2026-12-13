package com.analytics.concurrent;

import java.util.LinkedList;
import java.util.Queue;

/**
 * A bounded buffer (fixed capacity queue) shared by PRODUCER and CONSUMER threads.
 * This is the classic inter-thread communication example.
 *
 *   monitor            : the buffer object itself; "synchronized" methods lock it (intrinsic lock)
 *   guarded block      : while (condition is not true) wait();   -> the thread sleeps and RELEASES the lock
 *   notifyAll()        : wakes every waiting thread, each one checks its condition again
 *
 * Why while and not if?  A woken thread must re-check the condition: another thread may have taken the
 * free place first, or the wake-up may be "spurious" (happens without any notify).
 * Why notifyAll and not notify?  Producers and consumers wait on the SAME monitor; notify() could wake
 * a thread of the wrong kind and the right one would sleep forever (a "lost wake-up" / deadlock).
 * No deadlock: there is only ONE lock, so threads can never wait for each other's locks in a circle.
 */
public class BoundedBuffer<T> {
    private final Queue<T> items = new LinkedList<>();
    private final int capacity;
    private boolean closed = false;
    private long totalPut = 0;
    private long totalTaken = 0;

    public BoundedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        this.capacity = capacity;
    }

    /** Producer side: waits while the buffer is full. Returns false if the buffer was closed. */
    public synchronized boolean put(T item) throws InterruptedException {
        while (items.size() == capacity && !closed) {   // guarded block
            wait();                                      // buffer full: sleep until a consumer makes room
        }
        if (closed) {
            return false;
        }
        items.add(item);
        totalPut++;
        notifyAll();                                     // tell sleeping consumers: "there is something to take"
        return true;
    }

    /**
     * Like put(), but gives up after timeoutMillis. A web request must not wait forever,
     * so the dashboard uses this version. Returns true if the item was added.
     */
    public synchronized boolean offer(T item, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (items.size() == capacity && !closed) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return false;                            // still full after the timeout
            }
            wait(remaining);                             // timed wait
        }
        if (closed) {
            return false;
        }
        items.add(item);
        totalPut++;
        notifyAll();
        return true;
    }

    /** Consumer side: waits while the buffer is empty. Returns null when the buffer is closed and empty. */
    public synchronized T take() throws InterruptedException {
        while (items.isEmpty() && !closed) {             // guarded block
            wait();                                      // buffer empty: sleep until a producer adds something
        }
        if (items.isEmpty()) {
            return null;                                 // closed and nothing left: consumer can finish
        }
        T item = items.remove();
        totalTaken++;
        notifyAll();                                     // tell sleeping producers: "there is room again"
        return item;
    }

    /** No more items will be accepted. Wakes everybody so waiting consumers can finish (clean shutdown). */
    public synchronized void close() {
        closed = true;
        notifyAll();
    }

    public synchronized int size() {
        return items.size();
    }

    public int getCapacity() {
        return capacity;
    }

    public synchronized boolean isFull() {
        return items.size() == capacity;
    }

    public synchronized boolean isEmpty() {
        return items.isEmpty();
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    public synchronized long getTotalPut() {
        return totalPut;
    }

    public synchronized long getTotalTaken() {
        return totalTaken;
    }
}
