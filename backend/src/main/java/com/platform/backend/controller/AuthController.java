package com.platform.backend.controller;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.platform.backend.entity.User;
import com.platform.backend.repository.UserRepository;
import com.platform.backend.security.JwtUtil;
import com.platform.backend.security.LoginThrottle;
import com.platform.backend.service.CodeService;
import com.platform.backend.service.EmailService;
import com.platform.backend.service.GoogleVerifier;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_BYTES = 72; // BCrypt ignores/rejects anything longer

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final LoginThrottle throttle;
    private final CodeService codes;
    private final EmailService email;
    private final GoogleVerifier google;

    /** Used to spend the same time on unknown e-mails as on wrong passwords. */
    private final String dummyHash;

    public AuthController(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtUtil jwtUtil,
                          LoginThrottle throttle, CodeService codes, EmailService email,
                          GoogleVerifier google) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.throttle = throttle;
        this.codes = codes;
        this.email = email;
        this.google = google;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    /** Tells the front-end which optional sign-in features are switched on. */
    @GetMapping("/config")
    public Map<String, Object> config() {
        return Map.of("emailCodes", email.isEnabled(), "googleClientId", google.clientId());
    }

    @PostMapping("/login")
    public Map<String, String> login(@RequestBody Map<String, String> req) {
        String address = normaliseEmail(req.get("email"));
        String password = req.get("password");

        if (address == null || password == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email and password are required");
        }
        throttle.attempt(address);

        User user = userRepository.findByEmailIgnoreCase(address).orElse(null);

        // one generic message for "no such user" and "wrong password" (no account enumeration)
        if (user == null) {
            passwordEncoder.matches(password, dummyHash);
            throw invalidCredentials();
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw invalidCredentials();
        }
        throttle.clear(address);
        return session(user);
    }

    /** Step 1 of sign-up when e-mail codes are enabled. */
    @PostMapping("/register/code")
    public Map<String, String> registerCode(@RequestBody Map<String, String> req) {
        requireEmailEnabled();
        String address = validEmail(req.get("email"));
        requireUnused(address);
        codes.issue(address, CodeService.REGISTER);
        return Map.of("message", "We sent a 6-digit code to " + address);
    }

    @PostMapping("/register")
    public Map<String, String> register(@RequestBody Map<String, String> req) {
        String name = req.get("name") == null ? "" : req.get("name").trim();
        if (name.isEmpty() || name.length() > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name must be 1-50 characters");
        }
        String address = validEmail(req.get("email"));
        String password = validPassword(req.get("password"));
        requireUnused(address);

        boolean verified = email.isEnabled();
        if (verified) {
            codes.verify(address, CodeService.REGISTER, req.get("code"));
        }

        User user = new User();
        user.setName(name);
        user.setEmail(address);
        user.setPassword(passwordEncoder.encode(password));
        user.setRole("CANDIDATE"); // admins are promoted directly in the database
        user.setEmailVerified(verified);
        userRepository.save(user);

        return session(user);
    }

    @PostMapping("/google")
    public Map<String, String> googleSignIn(@RequestBody Map<String, String> req) {
        GoogleVerifier.GoogleUser account = google.verify(req.get("credential"));
        String address = normaliseEmail(account.email());

        User user = userRepository.findByEmailIgnoreCase(address).orElse(null);
        if (user == null) {
            String name = account.name() == null || account.name().isBlank()
                    ? address.substring(0, address.indexOf('@')) : account.name().trim();
            user = new User();
            user.setName(name.length() > 50 ? name.substring(0, 50) : name);
            user.setEmail(address);
            user.setRole("CANDIDATE");
            user.setPassword(passwordEncoder.encode(randomPassword()));
            user.setEmailVerified(true);
            userRepository.save(user);
        } else if (!user.isEmailVerified()) {
            // Whoever registered this address never proved they own it; Google just did. Drop the
            // old password and sessions so a stranger who pre-registered it is locked out.
            user.setPassword(passwordEncoder.encode(randomPassword()));
            user.setPasswordChangedAt(System.currentTimeMillis() / 1000);
            user.setEmailVerified(true);
            userRepository.save(user);
        }
        return session(user);
    }

    /** Always answers the same way, so it cannot be used to discover who has an account. */
    @PostMapping("/password/forgot")
    public Map<String, String> forgotPassword(@RequestBody Map<String, String> req) {
        requireEmailEnabled();
        String address = validEmail(req.get("email"));
        if (userRepository.findByEmailIgnoreCase(address).isPresent()) {
            // sent in the background so the response time does not reveal that the account exists
            CompletableFuture.runAsync(() -> codes.issue(address, CodeService.RESET))
                    .exceptionally(e -> {
                        LoggerFactory.getLogger(AuthController.class)
                                .warn("Reset code not sent: {}", e.getMessage());
                        return null;
                    });
        }
        return Map.of("message", "If an account exists for that address, a 6-digit code is on its way.");
    }

    @PostMapping("/password/reset")
    public Map<String, String> resetPassword(@RequestBody Map<String, String> req) {
        requireEmailEnabled();
        String address = validEmail(req.get("email"));
        String password = validPassword(req.get("password"));
        codes.verify(address, CodeService.RESET, req.get("code"));

        User user = userRepository.findByEmailIgnoreCase(address)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account not found"));
        user.setPassword(passwordEncoder.encode(password));
        user.setPasswordChangedAt(System.currentTimeMillis() / 1000);
        user.setEmailVerified(true);
        userRepository.save(user);
        throttle.clear(address);
        return session(user);
    }

    private void requireEmailEnabled() {
        if (!email.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "E-mail codes are not enabled");
        }
    }

    private void requireUnused(String address) {
        if (userRepository.findByEmailIgnoreCase(address).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
    }

    private static String validEmail(String raw) {
        String address = normaliseEmail(raw);
        if (address == null || address.length() > 254 || !EMAIL.matcher(address).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please enter a valid email address");
        }
        return address;
    }

    private static String validPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES
                || password.chars().noneMatch(Character::isLetter)
                || password.chars().noneMatch(Character::isDigit)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Password must be at least " + MIN_PASSWORD_LENGTH + " characters with a letter and a number");
        }
        return password;
    }

    private static String randomPassword() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private Map<String, String> session(User user) {
        return Map.of(
                "token", jwtUtil.generateToken(user.getEmail()),
                "userId", String.valueOf(user.getId()),
                "name", user.getName(),
                "role", user.getRole());
    }

    private static String normaliseEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private static ResponseStatusException invalidCredentials() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
    }
}
