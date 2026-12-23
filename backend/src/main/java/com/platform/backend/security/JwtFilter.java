package com.platform.backend.security;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.platform.backend.entity.User;
import com.platform.backend.repository.UserRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authenticates a request from its {@code Authorization: Bearer <jwt>} header. The user and their
 * <em>current</em> role are loaded from the database, so deleted users and role changes take
 * effect immediately. A missing or invalid token simply leaves the request unauthenticated; the
 * rules in {@code SecurityConfig} decide whether that is acceptable for the endpoint.
 */
public class JwtFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;

    public JwtFilter(JwtUtil jwtUtil, UserRepository userRepository) {
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            JwtUtil.TokenInfo token = jwtUtil.validate(header.substring(7));

            if (token != null) {
                userRepository.findByEmail(token.email()).ifPresent(user -> {
                    // a password reset signs out every session that existed before it
                    if (user.getPasswordChangedAt() != null
                            && token.issuedAtSeconds() < user.getPasswordChangedAt()) {
                        return;
                    }
                    String role = user.getRole() == null ? "CANDIDATE" : user.getRole();
                    var authentication = new UsernamePasswordAuthenticationToken(
                            user, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                });
            }
        }

        filterChain.doFilter(request, response);
    }
}
