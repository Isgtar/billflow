-- ============================================================
-- The four scenarios as plain SQL, ready to paste into psql.
-- The Java program uses PreparedStatements; this file is the
-- reference version for reports and review.
-- Replace the bill id / address literals with your own values.
-- ============================================================

-- ------------------------------------------------------------
-- Scenario 1: current occupants of a property, with their fractions
-- ------------------------------------------------------------
SELECT p.name                                              AS occupant,
       o.start_date                                        AS moved_in,
       COALESCE(o.end_date::text, 'still living')           AS moved_out,
       ROUND(o.responsibility_fraction * 100, 0) || '%'     AS share
FROM occupancy o
JOIN person p ON p.person_id = o.person_id
WHERE o.address = 'U1, 12 Broadway St.'
  AND o.start_date <= CURRENT_DATE
  AND (o.end_date IS NULL OR o.end_date >= CURRENT_DATE)
ORDER BY o.responsibility_fraction DESC;

-- ------------------------------------------------------------
-- Scenario 2: who pays a given bill, and how much each owes
--   EQUAL        -> amount / number of current occupants
--   PROPORTIONAL -> amount * own fraction / sum of all fractions
-- Note: the "owner-occupant does not pay self-rent" rule is applied
-- in the Java layer, not in this query.
-- ------------------------------------------------------------
WITH b AS (
    SELECT bill_id, address, issue_date FROM bill WHERE bill_id = 'B01'
),
occ AS (
    SELECT o.person_id, p.name, o.responsibility_fraction
    FROM b
    JOIN occupancy o
      ON o.address = b.address
     AND o.start_date <= b.issue_date
     AND (o.end_date IS NULL OR o.end_date >= b.issue_date)
    JOIN person p ON p.person_id = o.person_id
),
n AS (SELECT count(*) AS c, SUM(responsibility_fraction) AS sf FROM occ)
SELECT occ.name AS payer,
       ROUND(SUM(
           CASE WHEN c.split_method = 'EQUAL'
                THEN i.amount / n.c
                ELSE i.amount * occ.responsibility_fraction / n.sf
           END), 2) AS amount_owed
FROM b
JOIN bill_item i        ON i.bill_id = b.bill_id
JOIN charge_category c  ON c.category_name = i.category_name
CROSS JOIN n
JOIN occ ON TRUE
GROUP BY occ.name
ORDER BY amount_owed DESC;

-- ------------------------------------------------------------
-- Scenario 3: taxable items on a bill, and the total tax
-- ------------------------------------------------------------
SELECT i.item_number                            AS item,
       i.category_name                          AS category,
       i.amount                                 AS amount,
       CASE WHEN i.tax_rate = 0 THEN 'exempt'
            ELSE ROUND(i.tax_rate * 100, 0) || '%' END AS tax_rate,
       ROUND(i.amount * i.tax_rate, 2)          AS tax
FROM bill_item i
WHERE i.bill_id = 'B02'
ORDER BY i.item_number;

SELECT ROUND(SUM(i.amount * i.tax_rate), 2) AS total_tax
FROM bill_item i
WHERE i.bill_id = 'B02';

-- ------------------------------------------------------------
-- Scenario 4: full payment history of a bill and whether it is settled
-- ------------------------------------------------------------
WITH t AS (
    SELECT bill_id,
           SUM(amount)            AS item_total,
           SUM(amount * tax_rate) AS tax
    FROM bill_item WHERE bill_id = 'B03'
    GROUP BY bill_id
),
p AS (
    SELECT bill_id, SUM(amount) AS paid
    FROM payment WHERE bill_id = 'B03'
    GROUP BY bill_id
),
r AS (
    SELECT bill_id, SUM(amount) AS refunded
    FROM refund WHERE bill_id = 'B03'
    GROUP BY bill_id
)
SELECT t.bill_id                                   AS bill,
       t.item_total                                AS item_total,
       t.tax                                       AS tax,
       COALESCE(r.refunded, 0)                     AS refunded,
       t.item_total + t.tax - COALESCE(r.refunded, 0) AS net_due,
       COALESCE(p.paid, 0)                         AS paid,
       ROUND(t.item_total + t.tax - COALESCE(r.refunded, 0)
             - COALESCE(p.paid, 0), 2)             AS outstanding,
       CASE WHEN COALESCE(p.paid, 0) >= t.item_total + t.tax - COALESCE(r.refunded, 0)
            THEN 'settled' ELSE 'outstanding' END  AS status
FROM t
LEFT JOIN p ON p.bill_id = t.bill_id
LEFT JOIN r ON r.bill_id = t.bill_id;

-- payment detail
SELECT pay.payment_date AS paid_on, pe.name AS payer, pay.amount
FROM payment pay
JOIN person pe ON pe.person_id = pay.person_id
WHERE pay.bill_id = 'B03'
ORDER BY pay.payment_date;

-- reminders issued on the bill
SELECT reminder_number AS reminder, updated_deadline, amount_remaining
FROM reminder WHERE bill_id = 'B03' ORDER BY reminder_number;

-- refunds and how they were allocated (allocated / disbursed / still owed)
SELECT pe.name                              AS payee,
       a.allocated_amount                   AS allocated,
       a.amount_disbursed                   AS disbursed,
       a.allocated_amount - a.amount_disbursed AS undisbursed
FROM refund r
JOIN allocation a ON a.refund_id = r.refund_id
JOIN person pe    ON pe.person_id = a.person_id
WHERE r.bill_id = 'B03'
ORDER BY pe.name;
