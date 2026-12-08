-- Claimants can withdraw an open claim: new terminal status WITHDRAWN.
ALTER TABLE claim DROP CONSTRAINT claim_status_check;
ALTER TABLE claim ADD CONSTRAINT claim_status_check
    CHECK (status IN ('SUBMITTED', 'IN_REVIEW', 'AWAITING_INFORMATION', 'SETTLED', 'REJECTED', 'WITHDRAWN'));
