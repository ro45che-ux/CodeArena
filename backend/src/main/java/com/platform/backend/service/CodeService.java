package com.platform.backend.service;

import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.platform.backend.entity.EmailCode;
import com.platform.backend.repository.EmailCodeRepository;

/**
 * Six-digit e-mail codes: valid for 10 minutes, single use, at most 5 guesses, one e-mail per
 * address per minute and a global hourly cap so the mail quota cannot be drained.
 */
@Service
public class CodeService {

    public static final String REGISTER = "REGISTER";
    public static final String RESET = "RESET";

    private static final Logger log = LoggerFactory.getLogger(CodeService.class);
    private static final long VALID_MS = 10 * 60_000;
    private static final long RESEND_MS = 60_000;
    private static final int MAX_ATTEMPTS = 5;
    private static final int MAX_PER_HOUR = 100;

    private final EmailCodeRepository codes;
    private final EmailService email;
    private final PasswordEncoder encoder;
    private final SecureRandom random = new SecureRandom();
    private final Deque<Long> recentSends = new ArrayDeque<>();

    public CodeService(EmailCodeRepository codes, EmailService email, PasswordEncoder encoder) {
        this.codes = codes;
        this.email = email;
        this.encoder = encoder;
    }

    public synchronized void issue(String address, String purpose) {
        long now = System.currentTimeMillis();
        EmailCode row = codes.findByEmailAndPurpose(address, purpose).orElseGet(EmailCode::new);
        if (row.getId() != null && now - row.getSentAt() < RESEND_MS) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "A code was just sent. Please wait a minute before asking for another.");
        }
        while (!recentSends.isEmpty() && now - recentSends.peekFirst() > 3_600_000) {
            recentSends.pollFirst();
        }
        if (recentSends.size() >= MAX_PER_HOUR) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many e-mails are being sent. Please try again later.");
        }

        String code = String.format("%06d", random.nextInt(1_000_000));
        String action = REGISTER.equals(purpose) ? "finish creating your account" : "reset your password";
        try {
            email.send(address, "Your CodeArena code: " + code,
                    "Your code to " + action + " is " + code + ".\n\nIt expires in 10 minutes. "
                            + "If you did not ask for it, you can ignore this e-mail.");
        } catch (RuntimeException e) {
            log.error("Could not send e-mail: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not send the e-mail. Please try again later.");
        }
        recentSends.addLast(now);

        row.setEmail(address);
        row.setPurpose(purpose);
        row.setCodeHash(encoder.encode(code));
        row.setSentAt(now);
        row.setExpiresAt(now + VALID_MS);
        row.setAttempts(0);
        codes.save(row);
    }

    /** Consumes the code if it is right; otherwise counts the guess and throws 400. */
    public synchronized void verify(String address, String purpose, String code) {
        EmailCode row = codes.findByEmailAndPurpose(address, purpose).orElse(null);
        if (row == null || code == null
                || row.getExpiresAt() < System.currentTimeMillis()
                || row.getAttempts() >= MAX_ATTEMPTS) {
            throw invalid();
        }
        if (!encoder.matches(code.trim(), row.getCodeHash())) {
            row.setAttempts(row.getAttempts() + 1);
            codes.save(row);
            throw invalid();
        }
        codes.delete(row);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "That code is wrong or has expired. Request a new one.");
    }
}
