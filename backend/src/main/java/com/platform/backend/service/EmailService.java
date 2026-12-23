package com.platform.backend.service;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/**
 * Sends mail through Brevo's HTTP API. An HTTP API is used because free Render services block
 * outgoing SMTP ports. Disabled (and e-mail codes switched off) until both settings are present.
 */
@Service
public class EmailService {

    private final String apiKey;
    private final String from;

    public EmailService(@Value("${app.mail.brevo-api-key:}") String apiKey,
                        @Value("${app.mail.from:}") String from) {
        this.apiKey = apiKey.trim();
        this.from = from.trim();
    }

    public boolean isEnabled() {
        return !apiKey.isEmpty() && !from.isEmpty();
    }

    /** Throws a RuntimeException if the provider does not accept the message. */
    public void send(String to, String subject, String text) {
        RestClient.create().post()
                .uri("https://api.brevo.com/v3/smtp/email")
                .header("api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "sender", Map.of("email", from, "name", "CodeArena"),
                        "to", List.of(Map.of("email", to)),
                        "subject", subject,
                        "textContent", text))
                .retrieve()
                .toBodilessEntity();
    }
}
