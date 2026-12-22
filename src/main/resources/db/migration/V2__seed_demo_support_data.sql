INSERT INTO accounts (account_id, customer_name, plan_name, service_status, zip_code) VALUES
    ('ACC-1001', 'Avery Morgan', 'Fiber 1 Gig', 'ACTIVE', '98101'),
    ('ACC-1002', 'Jordan Lee', 'Home Internet 300', 'ACTIVE', '60601'),
    ('ACC-1003', 'Riley Chen', 'Fiber 500', 'ACTIVE', '98101'),
    ('ACC-1004', 'Sam Patel', 'Home Internet 100', 'SUSPENDED', '30303');

INSERT INTO invoices (invoice_id, account_id, due_date, amount_due, status) VALUES
    ('INV-2026-1001', 'ACC-1001', CURRENT_DATE + 10, 79.99, 'OPEN'),
    ('INV-2026-1002', 'ACC-1001', CURRENT_DATE - 20, 74.99, 'PAID'),
    ('INV-2026-1003', 'ACC-1002', CURRENT_DATE - 4, 54.99, 'OVERDUE'),
    ('INV-2026-1004', 'ACC-1003', CURRENT_DATE + 7, 64.99, 'OPEN'),
    ('INV-2026-1005', 'ACC-1004', CURRENT_DATE + 5, 39.99, 'OPEN');

INSERT INTO outages (outage_id, zip_code, summary, status, estimated_resolution) VALUES
    ('OUT-SEA-204', '98101', 'A fiber distribution cabinet is being repaired near downtown Seattle.', 'OPEN',
        CURRENT_TIMESTAMP + INTERVAL '2 hours'),
    ('OUT-CHI-118', '60601', 'A localized network maintenance window is affecting a small service area.', 'OPEN',
        CURRENT_TIMESTAMP + INTERVAL '4 hours');
