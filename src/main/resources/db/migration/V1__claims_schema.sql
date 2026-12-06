-- Reference data ------------------------------------------------------------
CREATE TABLE team (
    id               VARCHAR(50)  PRIMARY KEY,
    name             VARCHAR(100) NOT NULL,
    market           VARCHAR(10)  NOT NULL,
    line_of_business VARCHAR(20)  NOT NULL CHECK (line_of_business IN ('MOTOR', 'PROPERTY')),
    UNIQUE (market, line_of_business)          -- routing key: one team per market + LoB
);

CREATE TABLE staff_member (
    id      VARCHAR(50)  PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    role    VARCHAR(20)  NOT NULL CHECK (role IN ('HANDLER', 'MANAGER')),
    team_id VARCHAR(50)  NOT NULL REFERENCES team (id)
);

CREATE TABLE claimant (
    id         VARCHAR(50)  PRIMARY KEY,
    name       VARCHAR(200) NOT NULL,
    email      VARCHAR(200),
    phone      VARCHAR(50),
    created_at TIMESTAMPTZ  NOT NULL
);

-- Claims ----------------------------------------------------------------------
CREATE SEQUENCE claim_number_seq;

CREATE TABLE claim (
    id                   UUID          PRIMARY KEY,
    claim_number         VARCHAR(30)   NOT NULL UNIQUE,
    policy_number        VARCHAR(50)   NOT NULL,
    claimant_id          VARCHAR(50)   NOT NULL REFERENCES claimant (id),
    market               VARCHAR(10)   NOT NULL,
    line_of_business     VARCHAR(20)   NOT NULL CHECK (line_of_business IN ('MOTOR', 'PROPERTY')),
    incident_date        DATE          NOT NULL,
    incident_description TEXT          NOT NULL,
    incident_details     JSONB,                    -- motor/property specifics; not queried, so not normalised
    status               VARCHAR(30)   NOT NULL
        CHECK (status IN ('SUBMITTED', 'IN_REVIEW', 'AWAITING_INFORMATION', 'SETTLED', 'REJECTED')),
    team_id              VARCHAR(50)   NOT NULL REFERENCES team (id),
    assigned_handler_id  VARCHAR(50)   REFERENCES staff_member (id),
    currency             VARCHAR(3)    NOT NULL,
    current_reserve      NUMERIC(15,2) NOT NULL DEFAULT 0 CHECK (current_reserve >= 0),
    settled_amount       NUMERIC(15,2),
    decision_reason      TEXT,
    reported_at          TIMESTAMPTZ   NOT NULL,
    assigned_at          TIMESTAMPTZ,
    decided_at           TIMESTAMPTZ,
    version              BIGINT        NOT NULL DEFAULT 0   -- optimistic locking (concurrent pick-up)
);

-- Handler queue: "unassigned claims for my team, oldest first"
CREATE INDEX ix_claim_team_status_reported ON claim (team_id, status, reported_at);
-- "My claims" for a handler
CREATE INDEX ix_claim_handler_status ON claim (assigned_handler_id, status);
-- Claimant tracking
CREATE INDEX ix_claim_claimant ON claim (claimant_id, reported_at DESC);
-- Exposure: open claims grouped by market / LoB
CREATE INDEX ix_claim_status_market_lob ON claim (status, market, line_of_business);

CREATE TABLE information_request (
    id           UUID        PRIMARY KEY,
    claim_id     UUID        NOT NULL REFERENCES claim (id),
    requested_by VARCHAR(50) NOT NULL,
    question     TEXT        NOT NULL,
    response     TEXT,
    status       VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'ANSWERED')),
    requested_at TIMESTAMPTZ NOT NULL,
    answered_at  TIMESTAMPTZ
);
CREATE INDEX ix_info_request_claim ON information_request (claim_id, status);

CREATE TABLE claim_status_history (
    id          UUID        PRIMARY KEY,
    claim_id    UUID        NOT NULL REFERENCES claim (id),
    from_status VARCHAR(30),
    to_status   VARCHAR(30) NOT NULL,
    actor_id    VARCHAR(50) NOT NULL,
    actor_role  VARCHAR(20) NOT NULL,
    note        TEXT,
    occurred_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_status_history_claim ON claim_status_history (claim_id, occurred_at);

CREATE TABLE reserve_movement (
    id              UUID          PRIMARY KEY,
    claim_id        UUID          NOT NULL REFERENCES claim (id),
    previous_amount NUMERIC(15,2) NOT NULL,
    new_amount      NUMERIC(15,2) NOT NULL,
    set_by          VARCHAR(50)   NOT NULL,
    reason          TEXT,
    occurred_at     TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_reserve_movement_claim ON reserve_movement (claim_id, occurred_at);
