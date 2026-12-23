package com.platform.backend.service;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Checks the ID token returned by "Sign in with Google": signature, expiry, issuer and audience. */
@Service
public class GoogleVerifier {

    public record GoogleUser(String email, String name) {}

    private static final List<String> ISSUERS = List.of("accounts.google.com", "https://accounts.google.com");

    private final String clientId;
    private final JwtDecoder decoder;

    public GoogleVerifier(@Value("${app.google.client-id:}") String clientId) {
        this.clientId = clientId.trim();
        this.decoder = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs").build();
    }

    public String clientId() {
        return clientId;
    }

    public GoogleUser verify(String credential) {
        if (clientId.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Google sign-in is not enabled");
        }
        try {
            Jwt jwt = decoder.decode(credential);
            List<String> audience = jwt.getAudience();
            if (!ISSUERS.contains(jwt.getClaimAsString("iss"))
                    || audience == null || !audience.contains(clientId)
                    || jwt.getExpiresAt() == null
                    || !Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))) {
                throw rejected();
            }
            return new GoogleUser(jwt.getClaimAsString("email"), jwt.getClaimAsString("name"));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            throw rejected();
        }
    }

    private static ResponseStatusException rejected() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google sign-in failed. Please try again.");
    }
}
