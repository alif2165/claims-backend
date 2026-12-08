-- Policy & Coverage --------------------------------------------------------------
-- A local stand-in for the policy administration system: just enough of a policy
-- to decide whether a claim is covered and how much it can pay.

CREATE TABLE policy (
    id               UUID         PRIMARY KEY,
    policy_number    VARCHAR(50)  NOT NULL UNIQUE,   -- what the claimant quotes
    holder_id        VARCHAR(50)  NOT NULL,          -- the claimant's X-Actor-Id
    market           VARCHAR(10)  NOT NULL,
    line_of_business VARCHAR(20)  NOT NULL CHECK (line_of_business IN ('MOTOR', 'PROPERTY')),
    status           VARCHAR(20)  NOT NULL CHECK (status IN ('ACTIVE', 'LAPSED', 'CANCELLED')),
    effective_from   DATE         NOT NULL,
    effective_to     DATE         NOT NULL,
    currency         VARCHAR(3)   NOT NULL,
    CHECK (effective_to >= effective_from)
);
CREATE INDEX ix_policy_holder ON policy (holder_id);

-- One row per peril (cause of loss) the policy covers. No row = not covered.
CREATE TABLE policy_coverage (
    id             UUID          PRIMARY KEY,
    policy_id      UUID          NOT NULL REFERENCES policy (id),
    peril          VARCHAR(30)   NOT NULL
        CHECK (peril IN ('FIRE', 'FLOOD', 'THEFT', 'ACCIDENTAL_DAMAGE', 'THIRD_PARTY')),
    coverage_limit NUMERIC(15,2) NOT NULL CHECK (coverage_limit > 0),   -- max payout for this peril
    excess         NUMERIC(15,2) NOT NULL DEFAULT 0 CHECK (excess >= 0), -- the part the customer pays
    UNIQUE (policy_id, peril)
);

-- Claim: link to the policy plus a snapshot of the coverage check taken at report time.
-- Nullable because claims reported before this migration have no policy link.
ALTER TABLE claim
    ADD COLUMN policy_id        UUID REFERENCES policy (id),
    ADD COLUMN peril            VARCHAR(30),
    ADD COLUMN coverage_verdict VARCHAR(20) CHECK (coverage_verdict IN ('COVERED', 'NOT_COVERED')),
    ADD COLUMN coverage_issues  VARCHAR(200),    -- comma-separated CoverageIssue codes
    ADD COLUMN coverage_limit   NUMERIC(15,2),
    ADD COLUMN coverage_excess  NUMERIC(15,2),
    ADD COLUMN assessed_loss    NUMERIC(15,2),   -- handler's assessment; payout = min(loss - excess, limit)
    ADD COLUMN decision_code    VARCHAR(30);     -- rejection reason code
CREATE INDEX ix_claim_policy ON claim (policy_id);

-- Seed policies -----------------------------------------------------------------
-- SG demo set for the Postman claimant (cust-postman): one of each outcome.
INSERT INTO policy (id, policy_number, holder_id, market, line_of_business, status, effective_from, effective_to, currency) VALUES
    ('a0000000-0000-0000-0000-000000000001', 'SG-PROP-0001',  'cust-postman', 'SG', 'PROPERTY', 'ACTIVE',    '2026-07-01', '2027-06-30', 'SGD'),
    ('a0000000-0000-0000-0000-000000000002', 'SG-MOTOR-0001', 'cust-postman', 'SG', 'MOTOR',    'LAPSED',    '2025-06-01', '2026-05-31', 'SGD'),
    ('a0000000-0000-0000-0000-000000000003', 'SG-MOTOR-0002', 'cust-postman', 'SG', 'MOTOR',    'ACTIVE',    '2026-06-01', '2027-05-31', 'SGD'),
    ('a0000000-0000-0000-0000-000000000004', 'SG-PROP-0002',  'cust-postman', 'SG', 'PROPERTY', 'CANCELLED', '2026-01-01', '2026-12-31', 'SGD');

INSERT INTO policy_coverage (id, policy_id, peril, coverage_limit, excess) VALUES
    -- SG-PROP-0001: no FLOOD row, so flood is not covered
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000001', 'FIRE',              500000, 1000),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000001', 'THEFT',              50000,  500),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000001', 'ACCIDENTAL_DAMAGE',  20000,  250),
    -- SG-MOTOR-0001 (lapsed) and SG-MOTOR-0002 (current): same cover
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000002', 'ACCIDENTAL_DAMAGE',  80000, 2000),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000002', 'THEFT',              80000, 1000),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000002', 'THIRD_PARTY',      1000000,    0),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000003', 'ACCIDENTAL_DAMAGE',  80000, 2000),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000003', 'THEFT',              80000, 1000),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000003', 'THIRD_PARTY',      1000000,    0),
    (gen_random_uuid(), 'a0000000-0000-0000-0000-000000000004', 'FIRE',              300000, 1000);

-- Every other region: one current motor and one current property policy for cust-postman,
-- so any regional deployment can be demoed. Amounts are in that region's currency.
INSERT INTO policy (id, policy_number, holder_id, market, line_of_business, status, effective_from, effective_to, currency)
SELECT gen_random_uuid(), r.market || '-' || l.code || '-0001', 'cust-postman', r.market, l.lob, 'ACTIVE',
       DATE '2026-07-01', DATE '2027-06-30', r.currency
FROM (VALUES ('AU', 'AUD'), ('NZ', 'NZD'), ('HK', 'HKD'), ('MY', 'MYR'), ('TH', 'THB')) AS r (market, currency),
     (VALUES ('MOTOR', 'MOTOR'), ('PROPERTY', 'PROP')) AS l (lob, code);

INSERT INTO policy_coverage (id, policy_id, peril, coverage_limit, excess)
SELECT gen_random_uuid(), p.id, c.peril, c.coverage_limit, c.excess
FROM policy p
JOIN (VALUES ('MOTOR', 'ACCIDENTAL_DAMAGE', 80000, 2000), ('MOTOR', 'THEFT', 80000, 1000),
             ('MOTOR', 'THIRD_PARTY', 1000000, 0),
             ('PROPERTY', 'FIRE', 500000, 1000), ('PROPERTY', 'THEFT', 50000, 500),
             ('PROPERTY', 'ACCIDENTAL_DAMAGE', 20000, 250))
     AS c (lob, peril, coverage_limit, excess) ON c.lob = p.line_of_business
WHERE p.market <> 'SG';
