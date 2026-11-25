-- Demo/take-home seed data. Fixed UUIDs (not gen_random_uuid()) so V3 and the README/
-- requests.http walkthrough can reference specific rows deterministically.

-- ===== teams (one per seeded market - see AI_JOURNAL.md for why 3, not 2) =====
INSERT INTO team (id, market, name) VALUES
    ('20000000-0000-0000-0000-000000000001', 'SG', 'Singapore Claims Team'),
    ('20000000-0000-0000-0000-000000000002', 'HK', 'Hong Kong Claims Team'),
    ('20000000-0000-0000-0000-000000000003', 'AU', 'Australia Claims Team');

-- ===== staff parties (4 handlers + 1 manager) =====
INSERT INTO party (id, type, name, email, phone, market) VALUES
    ('10000000-0000-0000-0000-000000000001', 'STAFF', 'Alice Tan',     'alice.tan@chubb-demo.com',     '+65 8100 0001', 'SG'),
    ('10000000-0000-0000-0000-000000000002', 'STAFF', 'Benny Wong',    'benny.wong@chubb-demo.com',    '+852 8100 0002', 'HK'),
    ('10000000-0000-0000-0000-000000000003', 'STAFF', 'Chloe Walsh',   'chloe.walsh@chubb-demo.com',   '+61 8100 0003', 'AU'),
    ('10000000-0000-0000-0000-000000000004', 'STAFF', 'Divya Pillai',  'divya.pillai@chubb-demo.com',  '+65 8100 0004', 'SG'),
    ('10000000-0000-0000-0000-000000000005', 'STAFF', 'Marcus Lee',    'marcus.lee@chubb-demo.com',    '+65 8100 0005', 'SG');

-- ===== handlers (4 HANDLER with different authority limits, 1 MANAGER) =====
INSERT INTO handler (id, party_id, team_id, role, authority_limit, currency) VALUES
    ('30000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'HANDLER', 20000.00,  'SGD'),
    ('30000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000002', 'HANDLER', 300000.00, 'HKD'),
    ('30000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000003', 'HANDLER', 20000.00,  'AUD'),
    ('30000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'HANDLER', 50000.00,  'SGD'),
    ('30000000-0000-0000-0000-000000000005', '10000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', 'MANAGER', 1000000.00,'SGD');

-- ===== claimant parties (5) =====
INSERT INTO party (id, type, name, email, phone, market) VALUES
    ('40000000-0000-0000-0000-000000000001', 'CLAIMANT', 'Rachel Koh',      'rachel.koh@example.com',      '+65 9100 0001', 'SG'),
    ('40000000-0000-0000-0000-000000000002', 'CLAIMANT', 'Wei Jie Lim',     'weijie.lim@example.com',      '+65 9100 0002', 'SG'),
    ('40000000-0000-0000-0000-000000000003', 'CLAIMANT', 'Samantha Chan',   'samantha.chan@example.com',   '+852 9100 0003', 'HK'),
    ('40000000-0000-0000-0000-000000000004', 'CLAIMANT', 'Derek Fung',      'derek.fung@example.com',      '+852 9100 0004', 'HK'),
    ('40000000-0000-0000-0000-000000000005', 'CLAIMANT', 'Olivia Baker',    'olivia.baker@example.com',    '+61 9100 0005', 'AU');

-- ===== policies (8, mix of MOTOR/PROPERTY across SG/HK/AU) =====
-- Policy 6 (HK MOTOR) intentionally expired (end_date in the past) to exercise the
-- "policy must be active" submission guard.
INSERT INTO policy (id, policy_number, holder_party_id, market, product_type, sum_insured, excess, currency, start_date, end_date) VALUES
    ('50000000-0000-0000-0000-000000000001', 'SG-POL-0001', '40000000-0000-0000-0000-000000000001', 'SG', 'MOTOR',    50000.00,   500.00,  'SGD', '2025-01-01', '2026-12-31'),
    ('50000000-0000-0000-0000-000000000002', 'SG-POL-0002', '40000000-0000-0000-0000-000000000002', 'SG', 'PROPERTY', 300000.00,  1000.00, 'SGD', '2025-06-01', '2027-05-31'),
    ('50000000-0000-0000-0000-000000000003', 'SG-POL-0003', '40000000-0000-0000-0000-000000000002', 'SG', 'MOTOR',    40000.00,   500.00,  'SGD', '2025-01-01', '2026-12-31'),
    ('50000000-0000-0000-0000-000000000004', 'HK-POL-0004', '40000000-0000-0000-0000-000000000003', 'HK', 'PROPERTY', 2000000.00, 5000.00, 'HKD', '2025-01-01', '2026-12-31'),
    ('50000000-0000-0000-0000-000000000005', 'HK-POL-0005', '40000000-0000-0000-0000-000000000004', 'HK', 'MOTOR',    200000.00,  2000.00, 'HKD', '2025-03-01', '2027-02-28'),
    ('50000000-0000-0000-0000-000000000006', 'HK-POL-0006', '40000000-0000-0000-0000-000000000003', 'HK', 'MOTOR',    150000.00,  1500.00, 'HKD', '2024-01-01', '2025-12-31'),
    ('50000000-0000-0000-0000-000000000007', 'AU-POL-0007', '40000000-0000-0000-0000-000000000005', 'AU', 'PROPERTY', 500000.00,  1000.00, 'AUD', '2025-01-01', '2026-12-31'),
    ('50000000-0000-0000-0000-000000000008', 'AU-POL-0008', '40000000-0000-0000-0000-000000000005', 'AU', 'MOTOR',    35000.00,   750.00,  'AUD', '2025-07-01', '2027-06-30');
