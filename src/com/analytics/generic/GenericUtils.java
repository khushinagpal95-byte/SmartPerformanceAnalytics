package com.analytics.generic;

import java.util.Collection;
import java.util.Optional;

/** Small generic METHODS (the type parameter is written before the return type). */
public final class GenericUtils {
    private GenericUtils() {
    }

    /** Bounded type: only objects that can be compared with each other (String, Integer, Double ...). */
    public static <E extends Comparable<? super E>> Optional<E> maxOf(Collection<? extends E> items) {
        E best = null;
        for (E item : items) {
            if (best == null || item.compareTo(best) > 0) {
                best = item;
            }
        }
        return Optional.ofNullable(best);
    }

    public static <E extends Comparable<? super E>> Optional<E> minOf(Collection<? extends E> items) {
        E best = null;
        for (E item : items) {
            if (best == null || item.compareTo(best) < 0) {
                best = item;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Unbounded wildcard: we do not care about the element type, only about how many there are. */
    public static int countAll(Collection<?> items) {
        return items.size();
    }

    /** Works for any type: returns the first element or the fallback. */
    public static <E> E firstOr(Collection<? extends E> items, E fallback) {
        return items.isEmpty() ? fallback : items.iterator().next();
    }
}
