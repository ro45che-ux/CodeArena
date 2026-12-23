package com.platform.backend.security;

import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Locks an e-mail address for 15 minutes after 5 wrong passwords (in memory, single instance). */
@Component
public class LoginThrottle {

    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MS = 15 * 60_000;

    private record Entry(int failures, long last) {}

    private final Map<String, Entry> entries = new HashMap<>();

    /** Counts the attempt before the password is checked, so parallel guesses cannot slip through. */
    public synchronized void attempt(String email) {
        long now = System.currentTimeMillis();
        entries.values().removeIf(e -> now - e.last() > LOCK_MS);
        Entry e = entries.get(email);
        if (e != null && e.failures() >= MAX_FAILURES) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong attempts. Try again in 15 minutes or reset your password.");
        }
        entries.put(email, new Entry(e == null ? 1 : e.failures() + 1, now));
    }

    public synchronized void clear(String email) {
        entries.remove(email);
    }
}
