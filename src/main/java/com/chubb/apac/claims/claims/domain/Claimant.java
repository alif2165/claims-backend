package com.chubb.apac.claims.claims.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;

/** Person reporting claims. Created on first report; id comes from the (stubbed) identity header. */
@Entity
public class Claimant {

    @Id
    private String id;
    private String name;
    private String email;
    private String phone;
    private Instant createdAt;

    protected Claimant() {
    }

    public Claimant(String id, String name, String email, String phone, Instant createdAt) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.phone = phone;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
}
