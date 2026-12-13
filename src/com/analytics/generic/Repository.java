package com.analytics.generic;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A reusable GENERIC in-memory repository.
 *
 *   ID extends Comparable<ID>  : bounded type - the key must be sortable (String, Integer ...), so we can use a TreeMap
 *   T                          : any kind of object (Student, ParentDetails, TaskInfo, even a plain String)
 *
 * Type safety: a Repository<String, Student> refuses a ParentDetails at COMPILE time, and get() needs no cast.
 * The ID of an item is found by the Function given to the constructor (a method reference such as Student::getRollNo).
 */
public class Repository<ID extends Comparable<ID>, T> {
    private final Map<ID, T> items = new TreeMap<>();       // diamond operator: <> infers <ID, T>
    private final Function<? super T, ? extends ID> idOf;

    public Repository(Function<? super T, ? extends ID> idOf) {
        this.idOf = idOf;
    }

    /** Stores the item; an item with the same ID is replaced. */
    public void store(T item) {
        items.put(idOf.apply(item), item);
    }

    /** Stores the item only if the ID is new. Returns false for a duplicate. */
    public boolean add(T item) {
        return items.putIfAbsent(idOf.apply(item), item) == null;
    }

    public Optional<T> get(ID id) {
        return Optional.ofNullable(items.get(id));
    }

    public boolean remove(ID id) {
        return items.remove(id) != null;
    }

    public int size() {
        return items.size();
    }

    public List<T> findAll() {
        return new ArrayList<>(items.values());
    }

    /** Predicate<? super T>: a filter written for a parent type (e.g. Person) also works for Student. */
    public List<T> findWhere(Predicate<? super T> filter) {
        List<T> result = new ArrayList<>();
        for (T item : items.values()) {
            if (filter.test(item)) {
                result.add(item);
            }
        }
        return result;
    }

    public <R> List<R> mapAll(Function<? super T, ? extends R> mapper) {
        List<R> result = new ArrayList<>();
        for (T item : items.values()) {
            result.add(mapper.apply(item));
        }
        return result;
    }

    /** Wildcard "? extends T": we only READ from the source, so a Collection<Student> can fill a Repository<..., Person>. */
    public void storeAll(Collection<? extends T> source) {
        for (T item : source) {
            store(item);
        }
    }

    /** Wildcard "? super T": we only WRITE into the target, so a Collection<Object> can receive Students. */
    public void copyInto(Collection<? super T> target) {
        target.addAll(items.values());
    }
}
