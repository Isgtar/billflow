-- ============================================================
-- BillFlow - shared-accommodation billing and payments
-- Relational schema mapped from the ER model in ISYS2120 Asst 1 (Part A)
-- Target: PostgreSQL 12+
-- ============================================================

DROP TABLE IF EXISTS tax_report_bill  CASCADE;
DROP TABLE IF EXISTS tax_report       CASCADE;
DROP TABLE IF EXISTS allocation       CASCADE;
DROP TABLE IF EXISTS refund           CASCADE;
DROP TABLE IF EXISTS reminder         CASCADE;
DROP TABLE IF EXISTS payment          CASCADE;
DROP TABLE IF EXISTS bill_item        CASCADE;
DROP TABLE IF EXISTS bill             CASCADE;
DROP TABLE IF EXISTS charge_category  CASCADE;
DROP TABLE IF EXISTS occupancy        CASCADE;
DROP TABLE IF EXISTS manages          CASCADE;
DROP TABLE IF EXISTS owns             CASCADE;
DROP TABLE IF EXISTS apartment        CASCADE;
DROP TABLE IF EXISTS stand_alone      CASCADE;
DROP TABLE IF EXISTS accommodation    CASCADE;
DROP TABLE IF EXISTS complex          CASCADE;
DROP TABLE IF EXISTS bank_account     CASCADE;
DROP TABLE IF EXISTS occupant         CASCADE;
DROP TABLE IF EXISTS owner            CASCADE;
DROP TABLE IF EXISTS manager          CASCADE;
DROP TABLE IF EXISTS person           CASCADE;

-- ---------- 1. Person and its overlapping subclasses (ISA) ----------
-- Occupant / Owner / Manager overlap: one person can hold several roles
-- at the same time and keeps a single person_id.
CREATE TABLE person (
    person_id          SERIAL PRIMARY KEY,
    unique_identifier  VARCHAR(32)  NOT NULL UNIQUE,
    name               VARCHAR(80)  NOT NULL,
    email              VARCHAR(120),
    mobile_number      VARCHAR(20)
);

CREATE TABLE manager (
    person_id  INTEGER PRIMARY KEY REFERENCES person(person_id) ON DELETE CASCADE,
    tax_number VARCHAR(20) NOT NULL
);

CREATE TABLE owner (
    person_id  INTEGER PRIMARY KEY REFERENCES person(person_id) ON DELETE CASCADE,
    tax_number VARCHAR(20) NOT NULL
);

CREATE TABLE occupant (
    person_id INTEGER PRIMARY KEY REFERENCES person(person_id) ON DELETE CASCADE
);

-- ---------- 2. Bank accounts ----------
-- An account is identified by BSB + account number.
-- Each person designates exactly one account to receive money (partial unique index below).
CREATE TABLE bank_account (
    bsb            CHAR(6)     NOT NULL,
    account_number VARCHAR(20) NOT NULL,
    account_name   VARCHAR(80) NOT NULL,
    person_id      INTEGER     NOT NULL REFERENCES person(person_id) ON DELETE CASCADE,
    is_receiving   BOOLEAN     NOT NULL DEFAULT FALSE,
    PRIMARY KEY (bsb, account_number)
);

-- A person may hold many accounts but only one receiving account.
CREATE UNIQUE INDEX ux_person_one_receiving
    ON bank_account(person_id) WHERE is_receiving;

-- ---------- 3. Accommodation and its ISA (stand-alone / apartment) ----------
CREATE TABLE complex (
    complex_address VARCHAR(120) PRIMARY KEY
);

CREATE TABLE accommodation (
    address           VARCHAR(120) PRIMARY KEY,
    contact_person_id INTEGER REFERENCES person(person_id)  -- HasContact
);

CREATE TABLE stand_alone (
    address       VARCHAR(120) PRIMARY KEY
                  REFERENCES accommodation(address) ON DELETE CASCADE,
    dwelling_type VARCHAR(30) NOT NULL
);

CREATE TABLE apartment (
    address         VARCHAR(120) PRIMARY KEY
                    REFERENCES accommodation(address) ON DELETE CASCADE,
    complex_address VARCHAR(120) NOT NULL
                    REFERENCES complex(complex_address)
);

-- ---------- 4. Ownership and property management ----------
CREATE TABLE owns (
    person_id INTEGER      NOT NULL REFERENCES owner(person_id) ON DELETE CASCADE,
    address   VARCHAR(120) NOT NULL REFERENCES accommodation(address) ON DELETE CASCADE,
    PRIMARY KEY (person_id, address)
);

CREATE TABLE manages (
    person_id       INTEGER      NOT NULL REFERENCES manager(person_id) ON DELETE CASCADE,
    complex_address VARCHAR(120) NOT NULL REFERENCES complex(complex_address) ON DELETE CASCADE,
    PRIMARY KEY (person_id, complex_address)
);

-- ---------- 5. Occupancy: dates and responsibility fraction ----------
CREATE TABLE occupancy (
    occupancy_id           SERIAL PRIMARY KEY,
    address                VARCHAR(120) NOT NULL
                           REFERENCES accommodation(address) ON DELETE CASCADE,
    person_id              INTEGER      NOT NULL
                           REFERENCES occupant(person_id) ON DELETE CASCADE,
    start_date             DATE         NOT NULL,
    end_date               DATE,                       -- NULL means still living there
    responsibility_fraction NUMERIC(5,4) NOT NULL DEFAULT 0.5,
    CHECK (end_date IS NULL OR end_date >= start_date),
    CHECK (responsibility_fraction >= 0 AND responsibility_fraction <= 1)
);

CREATE INDEX ix_occupancy_addr ON occupancy(address);

-- ---------- 6. Charge categories ----------
-- split_method: EQUAL = shared equally, PROPORTIONAL = by responsibility_fraction
CREATE TABLE charge_category (
    category_name VARCHAR(40) PRIMARY KEY,
    split_method  VARCHAR(15) NOT NULL,
    CHECK (split_method IN ('EQUAL', 'PROPORTIONAL'))
);

-- ---------- 7. Bills ----------
CREATE TABLE bill (
    bill_id        VARCHAR(12) PRIMARY KEY,
    address        VARCHAR(120) NOT NULL REFERENCES accommodation(address),
    issue_date     DATE         NOT NULL,
    due_date       DATE         NOT NULL,
    generated_date DATE         NOT NULL DEFAULT CURRENT_DATE,
    -- PayableTo: which account this bill should be paid into
    pay_bsb        CHAR(6),
    pay_account_no VARCHAR(20),
    FOREIGN KEY (pay_bsb, pay_account_no)
        REFERENCES bank_account(bsb, account_number)
);

-- ---------- 8. Bill items (weak entity of Bill) ----------
CREATE TABLE bill_item (
    bill_id       VARCHAR(12)    NOT NULL REFERENCES bill(bill_id) ON DELETE CASCADE,
    item_number   INTEGER        NOT NULL,
    category_name VARCHAR(40)    NOT NULL REFERENCES charge_category(category_name),
    amount        NUMERIC(12,2)  NOT NULL CHECK (amount >= 0),
    tax_rate      NUMERIC(4,3)   NOT NULL DEFAULT 0,
    PRIMARY KEY (bill_id, item_number),
    CHECK (tax_rate IN (0, 0.100))          -- only exempt (0) or 10% in this unit
);

-- ---------- 9. Reminders (weak entity of Bill) ----------
CREATE TABLE reminder (
    bill_id          VARCHAR(12) NOT NULL REFERENCES bill(bill_id) ON DELETE CASCADE,
    reminder_number  INTEGER     NOT NULL,
    updated_deadline DATE        NOT NULL,
    amount_remaining NUMERIC(12,2) NOT NULL CHECK (amount_remaining >= 0),
    PRIMARY KEY (bill_id, reminder_number)
);

-- ---------- 10. Payments ----------
CREATE TABLE payment (
    payment_id   SERIAL PRIMARY KEY,
    person_id    INTEGER       NOT NULL REFERENCES person(person_id),
    bill_id      VARCHAR(12)   NOT NULL REFERENCES bill(bill_id) ON DELETE CASCADE,
    payment_date DATE          NOT NULL,
    amount       NUMERIC(12,2) NOT NULL CHECK (amount > 0)
);

CREATE INDEX ix_payment_bill ON payment(bill_id);

-- ---------- 11. Refunds and their allocation ----------
CREATE TABLE refund (
    refund_id    SERIAL PRIMARY KEY,
    bill_id      VARCHAR(12)   NOT NULL,
    item_number  INTEGER       NOT NULL,
    refund_date  DATE          NOT NULL,
    amount       NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    FOREIGN KEY (bill_id, item_number)
        REFERENCES bill_item(bill_id, item_number) ON DELETE CASCADE
);

-- Is allocated: how a refund is split across the people originally charged,
-- and how much of each share has actually been paid out.
CREATE TABLE allocation (
    refund_id        INTEGER       NOT NULL REFERENCES refund(refund_id) ON DELETE CASCADE,
    person_id        INTEGER       NOT NULL REFERENCES person(person_id),
    allocated_amount NUMERIC(12,2) NOT NULL CHECK (allocated_amount >= 0),
    amount_disbursed NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (amount_disbursed >= 0),
    PRIMARY KEY (refund_id, person_id)
);

-- ---------- 12. Tax reports ----------
CREATE TABLE tax_report (
    report_id      SERIAL PRIMARY KEY,
    start_date     DATE NOT NULL,
    end_date       DATE NOT NULL,
    generated_date DATE NOT NULL DEFAULT CURRENT_DATE
);

CREATE TABLE tax_report_bill (
    report_id SERIAL  REFERENCES tax_report(report_id) ON DELETE CASCADE,
    bill_id   VARCHAR(12) REFERENCES bill(bill_id) ON DELETE CASCADE,
    PRIMARY KEY (report_id, bill_id)
);

-- ============================================================
-- Two business rules are deliberately NOT enforced by the schema,
-- because they combine item category, issuer and dwelling type
-- across several tables and cannot be expressed with CHECK:
--   1) a 'rent' item may only appear on a bill issued by the owner;
--   2) a 'manager fee' item may only appear on an apartment bill.
-- This matches the reasoning in Assignment 1, Part B 2.7: document the
-- constraint instead of forcing it into the diagram.
-- ============================================================
