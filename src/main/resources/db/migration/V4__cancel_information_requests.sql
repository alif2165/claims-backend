-- A claim can now be rejected while awaiting information; its open requests are closed as CANCELLED.
ALTER TABLE information_request DROP CONSTRAINT information_request_status_check;
ALTER TABLE information_request ADD CONSTRAINT information_request_status_check
    CHECK (status IN ('OPEN', 'ANSWERED', 'CANCELLED'));
