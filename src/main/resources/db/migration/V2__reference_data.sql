-- One team per (market, line of business), each with two handlers and one manager.
-- Markets are placeholders (ASSUMPTION): keep in sync with claims.markets in application.yml.
-- Ids are human-readable on purpose so the demo can pass them in X-Actor-Id headers.
INSERT INTO team (id, name, market, line_of_business)
SELECT m || '-' || l, m || ' ' || initcap(l) || ' Claims', m, l
FROM unnest(ARRAY['AU', 'NZ', 'SG', 'HK', 'MY', 'TH']) AS m,
     unnest(ARRAY['MOTOR', 'PROPERTY']) AS l;

INSERT INTO staff_member (id, name, role, team_id)
SELECT lower(t.id) || '-handler-' || n, t.name || ' Handler ' || n, 'HANDLER', t.id
FROM team t, generate_series(1, 2) AS n;

INSERT INTO staff_member (id, name, role, team_id)
SELECT lower(t.id) || '-manager', t.name || ' Manager', 'MANAGER', t.id
FROM team t;
