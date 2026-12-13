package com.analytics.security;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Login for teachers and admins. Parent contact details are only given to a logged-in user.
 *
 *  - passwords are never compared as plain text: each one is stored as a salted PBKDF2 hash
 *  - a successful login gives a random session token (kept in an HttpOnly cookie by the web layer)
 *  - 5 wrong passwords lock that user name for 60 seconds
 *  - a session expires after 30 minutes without activity
 *
 * Passwords come from config/app.properties (auth.teacher.password, auth.admin.password).
 */
public class AuthService {
    public enum Role { TEACHER, ADMIN }

    /** A logged-in user. */
    public static final class Session {
        private final String token;
        private final String username;
        private final Role role;
        private volatile long lastUsed;

        Session(String token, String username, Role role) {
            this.token = token;
            this.username = username;
            this.role = role;
            this.lastUsed = System.currentTimeMillis();
        }

        public String getToken() {
            return token;
        }

        public String getUsername() {
            return username;
        }

        public Role getRole() {
            return role;
        }
    }

    private static final class Credential {
        final Role role;
        final byte[] salt;
        final byte[] hash;

        Credential(Role role, byte[] salt, byte[] hash) {
            this.role = role;
            this.salt = salt;
            this.hash = hash;
        }
    }

    private static final int ITERATIONS = 20_000;
    private static final long SESSION_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MS = 60 * 1000L;
    public static final String DEFAULT_TEACHER_PASSWORD = "teacher123";
    public static final String DEFAULT_ADMIN_PASSWORD = "admin123";

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Credential> users = new HashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, int[]> failures = new ConcurrentHashMap<>();       // user -> {count}
    private final Map<String, Long> lockedUntil = new ConcurrentHashMap<>();
    private final boolean usingDefaultPasswords;

    public AuthService(String teacherPassword, String adminPassword) {
        users.put("teacher", create(Role.TEACHER, teacherPassword));
        users.put("admin", create(Role.ADMIN, adminPassword));
        this.usingDefaultPasswords = DEFAULT_TEACHER_PASSWORD.equals(teacherPassword)
                || DEFAULT_ADMIN_PASSWORD.equals(adminPassword);
    }

    public static AuthService fromProperties(Properties config) {
        return new AuthService(
                config.getProperty("auth.teacher.password", DEFAULT_TEACHER_PASSWORD).trim(),
                config.getProperty("auth.admin.password", DEFAULT_ADMIN_PASSWORD).trim());
    }

    public boolean isUsingDefaultPasswords() {
        return usingDefaultPasswords;
    }

    private Credential create(Role role, String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return new Credential(role, salt, hash(password, salt));
    }

    private byte[] hash(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException("Password hashing is not available", e);
        }
    }

    /** Returns the new session, or empty if the user name / password is wrong or the user is locked. */
    public Optional<Session> login(String username, String password) {
        String user = username == null ? "" : username.trim().toLowerCase();
        Long until = lockedUntil.get(user);
        if (until != null && until > System.currentTimeMillis()) {
            return Optional.empty();
        }
        Credential c = users.get(user);
        byte[] salt = c != null ? c.salt : new byte[16];
        byte[] attempt = hash(password == null ? "" : password, salt);   // always hash: same time for unknown users
        boolean ok = c != null && MessageDigest.isEqual(attempt, c.hash); // constant-time comparison
        if (!ok) {
            registerFailure(user);
            return Optional.empty();
        }
        failures.remove(user);
        lockedUntil.remove(user);
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        StringBuilder token = new StringBuilder();
        for (byte b : raw) {
            token.append(String.format("%02x", b));
        }
        Session session = new Session(token.toString(), user, c.role);
        sessions.put(session.token, session);
        return Optional.of(session);
    }

    private void registerFailure(String user) {
        int[] count = failures.computeIfAbsent(user, k -> new int[1]);
        count[0]++;
        if (count[0] >= MAX_FAILURES) {
            lockedUntil.put(user, System.currentTimeMillis() + LOCK_MS);
            count[0] = 0;
        }
    }

    public boolean isLocked(String username) {
        Long until = lockedUntil.get(username == null ? "" : username.trim().toLowerCase());
        return until != null && until > System.currentTimeMillis();
    }

    /** The session for this token if it exists and has not expired (and refreshes its timer). */
    public Optional<Session> authenticate(String token) {
        if (token == null || token.isEmpty()) {
            return Optional.empty();
        }
        Session s = sessions.get(token);
        if (s == null) {
            return Optional.empty();
        }
        long now = System.currentTimeMillis();
        if (now - s.lastUsed > SESSION_TIMEOUT_MS) {
            sessions.remove(token);
            return Optional.empty();
        }
        s.lastUsed = now;
        return Optional.of(s);
    }

    public void logout(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }
}
