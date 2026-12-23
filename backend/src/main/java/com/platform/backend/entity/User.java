package com.platform.backend.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.persistence.*;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String email;

    /** BCrypt hash. Accepted on input, never written to any JSON response. */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String password;

    private String role; // ADMIN or CANDIDATE

    /** True once the owner of the address has proved it (e-mail code or Google). */
    @JsonIgnore
    private Boolean emailVerified;

    /** Epoch seconds; login tokens issued before this are rejected. */
    @JsonIgnore
    private Long passwordChangedAt;

    @JsonIgnore
    public boolean isEmailVerified() {
        return Boolean.TRUE.equals(emailVerified);
    }

    public void setEmailVerified(boolean emailVerified) {
        this.emailVerified = emailVerified;
    }

    @JsonIgnore
    public Long getPasswordChangedAt() {
        return passwordChangedAt;
    }

    public void setPasswordChangedAt(Long passwordChangedAt) {
        this.passwordChangedAt = passwordChangedAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }
}
