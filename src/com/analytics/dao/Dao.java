package com.analytics.dao;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * DAO = Data Access Object. One DAO class knows the SQL of ONE table; the rest of the program never writes SQL.
 * This is a GENERIC interface: K is the type of the primary key, T is the type of the object stored.
 * Every method receives the Connection from the caller, so the caller decides when to commit or roll back
 * (that is how several DAO calls become ONE transaction).
 */
public interface Dao<K, T> {
    /** Insert the object, or update it if a row with the same key already exists. */
    void save(Connection con, T item) throws SQLException;

    Optional<T> findById(Connection con, K id) throws SQLException;

    List<T> findAll(Connection con) throws SQLException;

    /** Returns the number of deleted rows (0 or 1). */
    int delete(Connection con, K id) throws SQLException;
}
