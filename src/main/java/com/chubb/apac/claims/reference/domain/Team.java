package com.chubb.apac.claims.reference.domain;

import com.chubb.apac.claims.common.LineOfBusiness;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

/** Seeded reference data: a claims team owns one market + line of business. */
@Entity
public class Team {

    @Id
    private String id;
    private String name;
    private String market;
    @Enumerated(EnumType.STRING)
    private LineOfBusiness lineOfBusiness;

    protected Team() {
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getMarket() { return market; }
    public LineOfBusiness getLineOfBusiness() { return lineOfBusiness; }
}
