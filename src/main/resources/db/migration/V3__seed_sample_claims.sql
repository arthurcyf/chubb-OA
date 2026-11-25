-- Sample claims across every non-terminal-and-terminal status so reports and the work
-- queue have real data on first boot. Claim numbers are drawn from the real
-- claim_number_seq sequence (same format the app generates at runtime) so there is no
-- risk of colliding with claim numbers generated later by the running application.

-- C1: SUBMITTED, unassigned, SG MOTOR (policy 1 / claimant 1)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000001',
        'SG-MTR-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001',
        'SG', 'MOTOR', 50000.00, 500.00, 'SGD', 'SUBMITTED',
        '2026-11-20', '2026-11-21T09:00:00Z', 'Rear-end collision at a traffic junction.',
        'Orchard Road, Singapore', NULL, '20000000-0000-0000-0000-000000000001', 'STANDARD',
        '2026-12-05T09:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000001', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000001', NULL, '2026-11-21T09:00:00Z');

-- C2: UNDER_ASSESSMENT, assigned to Alice Tan (H1), SG PROPERTY (policy 2 / claimant 2)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000002',
        'SG-PTY-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000002',
        'SG', 'PROPERTY', 300000.00, 1000.00, 'SGD', 'UNDER_ASSESSMENT',
        '2026-11-10', '2026-11-11T10:00:00Z', 'Kitchen fire damage to cabinetry and flooring.',
        'Tampines, Singapore', '30000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001',
        'STANDARD', '2026-11-25T10:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000002', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000002', NULL, '2026-11-11T10:00:00Z'),
    ('60000000-0000-0000-0000-000000000002', 'SUBMITTED', 'UNDER_ASSESSMENT', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-12T09:00:00Z');

INSERT INTO claim_note (claim_id, author_id, body, internal, created_at) VALUES
    ('60000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001',
     'Reviewing supporting documents, looks straightforward.', TRUE, '2026-11-12T09:05:00Z');

-- C3: AWAITING_INFO, assigned to Benny Wong (H2), HK PROPERTY (policy 4 / claimant 3)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000003',
        'HK-PTY-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000003',
        'HK', 'PROPERTY', 2000000.00, 5000.00, 'HKD', 'AWAITING_INFO',
        '2026-10-15', '2026-10-16T08:30:00Z', 'Water damage from a burst pipe affecting two rooms.',
        'Causeway Bay, Hong Kong', '30000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000002',
        'STANDARD', '2026-10-30T08:30:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000003', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000003', NULL, '2026-10-16T08:30:00Z'),
    ('60000000-0000-0000-0000-000000000003', 'SUBMITTED', 'UNDER_ASSESSMENT', '10000000-0000-0000-0000-000000000002', NULL, '2026-10-17T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000003', 'UNDER_ASSESSMENT', 'AWAITING_INFO', '10000000-0000-0000-0000-000000000002', NULL, '2026-10-18T11:00:00Z');

INSERT INTO information_request (claim_id, requested_by, question, due_at, status) VALUES
    ('60000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000002',
     'Please provide repair quotes and photos of the damage.', '2026-12-02T00:00:00Z', 'OPEN');

-- C4: APPROVED, assigned to Benny Wong (H2), HK MOTOR (policy 5 / claimant 4)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000004',
        'HK-MTR-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000005', '40000000-0000-0000-0000-000000000004',
        'HK', 'MOTOR', 200000.00, 2000.00, 'HKD', 'APPROVED',
        '2026-09-01', '2026-09-02T11:00:00Z', 'Collision damage to the front bumper and headlight assembly.',
        'Kowloon, Hong Kong', '30000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000002',
        'STANDARD', '2026-09-16T11:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000004', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000004', NULL, '2026-09-02T11:00:00Z'),
    ('60000000-0000-0000-0000-000000000004', 'SUBMITTED', 'UNDER_ASSESSMENT', '10000000-0000-0000-0000-000000000002', NULL, '2026-09-03T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000004', 'UNDER_ASSESSMENT', 'APPROVED', '10000000-0000-0000-0000-000000000002', NULL, '2026-09-10T14:00:00Z');

INSERT INTO reserve_entry (claim_id, reserve_type, amount, currency, set_by, reason, set_at) VALUES
    ('60000000-0000-0000-0000-000000000004', 'INDEMNITY', 80000.00, 'HKD', '10000000-0000-0000-0000-000000000002', 'Initial assessment of repair cost.', '2026-09-09T10:00:00Z'),
    ('60000000-0000-0000-0000-000000000004', 'EXPENSE', 500.00, 'HKD', '10000000-0000-0000-0000-000000000002', 'Loss adjuster call-out fee.', '2026-09-09T10:00:00Z');

INSERT INTO claim_note (claim_id, author_id, body, internal, created_at) VALUES
    ('60000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000002',
     'Repair invoice matches assessed damage, approving reserve.', TRUE, '2026-09-10T13:55:00Z');

-- C5: SETTLED, assigned to Chloe Walsh (H3), AU PROPERTY (policy 7 / claimant 5)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000005',
        'AU-PTY-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000007', '40000000-0000-0000-0000-000000000005',
        'AU', 'PROPERTY', 500000.00, 1000.00, 'AUD', 'SETTLED',
        '2026-07-01', '2026-07-02T09:00:00Z', 'Storm damage to the roof and guttering.',
        'Bondi, Sydney', '30000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000003',
        'STANDARD', '2026-07-16T09:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000005', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000005', NULL, '2026-07-02T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000005', 'SUBMITTED', 'UNDER_ASSESSMENT', '10000000-0000-0000-0000-000000000003', NULL, '2026-07-03T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000005', 'UNDER_ASSESSMENT', 'APPROVED', '10000000-0000-0000-0000-000000000003', NULL, '2026-07-08T15:00:00Z'),
    ('60000000-0000-0000-0000-000000000005', 'APPROVED', 'SETTLED', '10000000-0000-0000-0000-000000000003', NULL, '2026-07-20T10:00:00Z');

INSERT INTO reserve_entry (claim_id, reserve_type, amount, currency, set_by, reason, set_at) VALUES
    ('60000000-0000-0000-0000-000000000005', 'INDEMNITY', 15000.00, 'AUD', '10000000-0000-0000-0000-000000000003', 'Roof repair quote received.', '2026-07-07T10:00:00Z'),
    ('60000000-0000-0000-0000-000000000005', 'EXPENSE', 300.00, 'AUD', '10000000-0000-0000-0000-000000000003', 'Loss adjuster call-out fee.', '2026-07-07T10:00:00Z'),
    ('60000000-0000-0000-0000-000000000005', 'INDEMNITY', 0.00, 'AUD', '10000000-0000-0000-0000-000000000003', 'Full and final settlement paid.', '2026-07-20T10:00:00Z');

INSERT INTO payment (claim_id, amount, currency, reference, paid_at) VALUES
    ('60000000-0000-0000-0000-000000000005', 15000.00, 'AUD', 'PAY-AU-0001', '2026-07-20T10:00:00Z');

-- C6: REJECTED, assigned to Chloe Walsh (H3), AU MOTOR (policy 8 / claimant 5)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000006',
        'AU-MTR-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000008', '40000000-0000-0000-0000-000000000005',
        'AU', 'MOTOR', 35000.00, 750.00, 'AUD', 'REJECTED',
        '2026-08-01', '2026-08-02T09:00:00Z', 'Damage claimed from a parking incident.',
        'Melbourne, Victoria', '30000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000003',
        'STANDARD', '2026-08-16T09:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000006', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000005', NULL, '2026-08-02T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000006', 'SUBMITTED', 'UNDER_ASSESSMENT', '10000000-0000-0000-0000-000000000003', NULL, '2026-08-03T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000006', 'UNDER_ASSESSMENT', 'REJECTED', '10000000-0000-0000-0000-000000000003',
     'EXCL_WEAR_AND_TEAR: loss excluded under policy wear-and-tear exclusion.', '2026-08-10T10:00:00Z');

-- C7: WITHDRAWN, never assigned, SG MOTOR (policy 3 / claimant 2)
INSERT INTO claim (id, claim_number, policy_id, claimant_id, market, product_type, sum_insured, excess,
                    currency, status, incident_date, reported_at, loss_description, loss_location,
                    assigned_handler_id, team_id, priority, sla_due_at)
VALUES ('60000000-0000-0000-0000-000000000007',
        'SG-MTR-2026-' || lpad(nextval('claim_number_seq')::text, 6, '0'),
        '50000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000002',
        'SG', 'MOTOR', 40000.00, 500.00, 'SGD', 'WITHDRAWN',
        '2026-11-01', '2026-11-02T09:00:00Z', 'Minor scrape against a carpark pillar.',
        'Jurong East, Singapore', NULL, '20000000-0000-0000-0000-000000000001', 'STANDARD',
        '2026-11-16T09:00:00Z');

INSERT INTO claim_status_history (claim_id, from_status, to_status, actor_id, reason, occurred_at) VALUES
    ('60000000-0000-0000-0000-000000000007', NULL, 'SUBMITTED', '40000000-0000-0000-0000-000000000002', NULL, '2026-11-02T09:00:00Z'),
    ('60000000-0000-0000-0000-000000000007', 'SUBMITTED', 'WITHDRAWN', '40000000-0000-0000-0000-000000000002',
     'Resolved privately with the other party.', '2026-11-04T16:00:00Z');
