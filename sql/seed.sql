-- ============================================================
-- BillFlow demo data
-- All dates are generated relative to CURRENT_DATE, so the dataset
-- always looks "live" no matter which day you import it.
-- Run after sql/schema.sql.
-- ============================================================

TRUNCATE tax_report_bill, tax_report, allocation, refund, reminder, payment, bill_item, bill,
         charge_category, occupancy, manages, owns, apartment, stand_alone,
         accommodation, complex, bank_account, occupant, owner, manager, person
    RESTART IDENTITY CASCADE;

-- ---------- people ----------
INSERT INTO person (person_id, unique_identifier, name, email, mobile_number) VALUES
 (1, 'USR-1001', 'Alice Chen',  'alice.chen@example.com',  '0412 000 101'),
 (2, 'USR-1002', 'Bob Li',      'bob.li@example.com',      '0412 000 102'),
 (3, 'USR-1003', 'Carol Wang',  'carol.wang@example.com',  '0412 000 103'),
 (4, 'USR-1004', 'Dan Zhao',    'dan.zhao@example.com',    '0412 000 104'),
 (5, 'USR-1005', 'Eve Sun',     'eve.sun@example.com',     '0412 000 105');

SELECT setval('person_person_id_seq', (SELECT MAX(person_id) FROM person));

-- Alice is an owner; Eve is both owner and occupant (overlapping subclasses)
INSERT INTO owner (person_id, tax_number) VALUES
 (1, 'TFN-778812'), (5, 'TFN-552201');
INSERT INTO occupant (person_id) VALUES (2), (3), (5);
INSERT INTO manager (person_id, tax_number) VALUES (4, 'TFN-990033');

-- ---------- bank accounts (one receiving account per person) ----------
INSERT INTO bank_account (bsb, account_number, account_name, person_id, is_receiving) VALUES
 ('062000', '12345678', 'Alice Chen', 1, TRUE),
 ('062000', '22345678', 'Dan Zhao',   4, TRUE),
 ('062000', '32345678', 'Eve Sun',    5, TRUE);

-- ---------- properties ----------
INSERT INTO complex (complex_address) VALUES ('Parramatta Central, 22 George St');

INSERT INTO accommodation (address, contact_person_id) VALUES
 ('U1, 12 Broadway St.', 2),
 ('U2, 12 Broadway St.', 1),
 ('5 King St, Newtown',  5);

INSERT INTO apartment (address, complex_address) VALUES
 ('U1, 12 Broadway St.', 'Parramatta Central, 22 George St'),
 ('U2, 12 Broadway St.', 'Parramatta Central, 22 George St');

INSERT INTO stand_alone (address, dwelling_type) VALUES
 ('5 King St, Newtown', 'house');

-- ---------- ownership and management ----------
INSERT INTO owns (person_id, address) VALUES
 (1, 'U1, 12 Broadway St.'),
 (1, 'U2, 12 Broadway St.'),
 (5, '5 King St, Newtown');

INSERT INTO manages (person_id, complex_address) VALUES
 (4, 'Parramatta Central, 22 George St');

-- ---------- occupancy ----------
-- U1 has two current occupants, 0.6 / 0.4
INSERT INTO occupancy (address, person_id, start_date, end_date, responsibility_fraction) VALUES
 ('U1, 12 Broadway St.', 2, CURRENT_DATE - 200, NULL, 0.60),
 ('U1, 12 Broadway St.', 3, CURRENT_DATE - 120, NULL, 0.40),
 ('5 King St, Newtown',  5, CURRENT_DATE - 300, NULL, 1.00);

-- ---------- charge categories ----------
INSERT INTO charge_category (category_name, split_method) VALUES
 ('rent',         'PROPORTIONAL'),
 ('power',        'PROPORTIONAL'),
 ('water',        'EQUAL'),
 ('cleaning',     'EQUAL'),
 ('council rates','EQUAL'),
 ('manager fee',  'EQUAL');

-- ---------- bills ----------
INSERT INTO bill (bill_id, address, issue_date, due_date, generated_date, pay_bsb, pay_account_no) VALUES
 ('B01', 'U1, 12 Broadway St.', CURRENT_DATE - 6,  CURRENT_DATE + 8,  CURRENT_DATE - 6,  '062000', '12345678'),
 ('B02', 'U1, 12 Broadway St.', CURRENT_DATE - 30, CURRENT_DATE - 16, CURRENT_DATE - 30, '062000', '12345678'),
 ('B03', 'U1, 12 Broadway St.', CURRENT_DATE - 60, CURRENT_DATE - 46, CURRENT_DATE - 60, '062000', '12345678'),
 ('B04', '5 King St, Newtown',  CURRENT_DATE - 12, CURRENT_DATE + 2,  CURRENT_DATE - 12, '062000', '32345678'),
 ('B05', 'U2, 12 Broadway St.', CURRENT_DATE - 20, CURRENT_DATE - 6,  CURRENT_DATE - 20, '062000', '12345678'),
 ('B06', '5 King St, Newtown',  CURRENT_DATE - 4,  CURRENT_DATE + 10, CURRENT_DATE - 4,  '062000', '32345678');

-- B01: a single power bill, split proportionally
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B01', 1, 'power',        200.00, 0.100);

-- B02: power / cleaning / council rates (tax demo: 20 + 10 + 0 = 30)
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B02', 1, 'power',        200.00, 0.100),
 ('B02', 2, 'cleaning',     100.00, 0.100),
 ('B02', 3, 'council rates', 50.00, 0.000);

-- B03: rent of 300 paid in three instalments, one reminder, later a 30 refund
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B03', 1, 'rent',         300.00, 0.000);

-- B04: owner-occupied house - no other occupants, utilities fall on the owner
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B04', 1, 'water',        120.00, 0.000);

-- B05: vacant unit (no occupants at all) - the owner carries the whole bill
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B05', 1, 'council rates', 90.00, 0.000);

-- B06: rent on a house the owner lives in - nobody pays, the owner pays no self-rent
INSERT INTO bill_item (bill_id, item_number, category_name, amount, tax_rate) VALUES
 ('B06', 1, 'rent',         500.00, 0.000);

-- ---------- payments ----------
INSERT INTO payment (person_id, bill_id, payment_date, amount) VALUES
 (2, 'B03', CURRENT_DATE - 55, 150.00),
 (3, 'B03', CURRENT_DATE - 50, 100.00),
 (3, 'B03', CURRENT_DATE - 40,  50.00),
 (2, 'B02', CURRENT_DATE - 25, 180.00);   -- B02 is still partially unpaid

-- ---------- reminders ----------
INSERT INTO reminder (bill_id, reminder_number, updated_deadline, amount_remaining) VALUES
 ('B03', 1, CURRENT_DATE - 42, 50.00),
 ('B02', 1, CURRENT_DATE - 10, 200.00);

-- ---------- refund: 30 on B03 rent, allocated 0.6 / 0.4 as originally charged ----------
INSERT INTO refund (refund_id, bill_id, item_number, refund_date, amount) VALUES
 (1, 'B03', 1, CURRENT_DATE - 20, 30.00);

INSERT INTO allocation (refund_id, person_id, allocated_amount, amount_disbursed) VALUES
 (1, 2, 18.00, 18.00),
 (1, 3, 12.00,  0.00);   -- Carol's 12 has not been paid out yet

-- ---------- tax report sample ----------
INSERT INTO tax_report (report_id, start_date, end_date, generated_date) VALUES
 (1, CURRENT_DATE - 90, CURRENT_DATE, CURRENT_DATE);

INSERT INTO tax_report_bill (report_id, bill_id) VALUES
 (1, 'B01'), (1, 'B02');

-- reset the sequences because ids were inserted explicitly above
SELECT setval('refund_refund_id_seq',     (SELECT MAX(refund_id) FROM refund));
SELECT setval('tax_report_report_id_seq', (SELECT MAX(report_id) FROM tax_report));
