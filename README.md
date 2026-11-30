# BillFlow — Shared-Accommodation Billing & Payments

A small but complete Java 17 + PostgreSQL application built from the ER model of a
shared-accommodation billing domain: it records occupancy, splits bills between the
people responsible for them, tracks tax, payments, reminders and refunds, and answers
the four query scenarios of the assignment.

> **Group project.** The ER model and the business rules were designed by the whole
> team as part of the ISYS2120 database design assignment. This repository is the
> group's shared implementation of that model as a working application.

---

## Table of contents

- [What it does](#what-it-does)
- [Quick start](#quick-start)
- [Project layout](#project-layout)
- [Data model](#data-model)
- [The four scenarios](#the-four-scenarios)
- [Edge cases covered by the demo data](#edge-cases-covered-by-the-demo-data)
- [Constraints left to the application layer](#constraints-left-to-the-application-layer)
- [Design notes](#design-notes)
- [Group contribution](#group-contribution)

---

## What it does

| | |
|---|---|
| **Split a bill** | Every charge category is either shared equally (`EQUAL`) or in proportion to each occupant's `responsibility_fraction` (`PROPORTIONAL`). Splits use the occupants **as at the bill's issue date**, never today's occupants. |
| **Handle the awkward cases** | No occupants at all -> the owner carries the whole bill. An owner who lives in their own property never pays rent to themselves. |
| **Tax** | Each bill item carries a `tax_rate` (exempt or 10%); the app totals the taxable base and the tax per bill. |
| **Lifecycle** | Payments, reminders and refunds are all attached to the bill; the app nets them and reports whether the bill is settled and by how much. |
| **Refunds** | A refund is allocated back to the people originally charged, separately from whether it has actually been disbursed. |

## Quick start

Requires JDK 17+ and PostgreSQL 12+.

```bat
:: 1. create the database
createdb billflow

:: 2. point the app at it
::    edit db.properties (copy db.properties.example if needed)

:: 3. build and run
build.bat
run.bat --init      :: create tables + load demo data
run.bat --demo      :: print all four scenarios
run.bat             :: interactive menu
```

A bundled throw-away cluster is included for convenience: `db-start.bat` runs a
separate PostgreSQL instance on port **55432** from the local `pgdata/` directory, so
you can try the app without touching an existing 5432 server. `db-stop.bat` shuts it
down. In that case `db.properties` uses `jdbc:postgresql://127.0.0.1:55432/billflow`
with an empty password.

The JDBC driver is committed in `lib/` so a clone runs without extra downloads.

## Project layout

```
billflow/
├─ src/billflow/
│  ├─ Db.java           thin JDBC wrapper: connect / query / update / run script
│  ├─ Scenarios.java    the four scenarios, bill listing, payment entry
│  └─ Main.java         CLI entry point, menu and argument parsing
├─ sql/
│  ├─ schema.sql        DDL: 21 tables, keys, CHECKs, one partial unique index
│  ├─ seed.sql          demo data (dates generated relative to CURRENT_DATE)
│  └─ scenarios.sql     the four scenarios written as plain SQL
├─ lib/postgresql-42.7.4.jar
├─ db.properties        connection settings (not committed - see .example)
├─ build.bat / run.bat  compile / run
└─ db-start.bat / db-stop.bat
```

## Data model

The ER model maps to twenty-one tables: The interesting parts:

| ER construct | Relational implementation | Why |
|---|---|---|
| `Person` with `Occupant` / `Owner` / `Manager` subclasses | `person` + three one-column subclass tables | The subclasses **overlap**: one person can be an owner, an occupant and a manager at once, and keeps a single `person_id`. |
| `Bank account` with "is receiving" | `bank_account` + partial unique index `WHERE is_receiving` | A person may hold many accounts but must designate exactly one to receive money. |
| `Accommodation` ISA `Stand-alone` / `Apartment` | `accommodation` + `stand_alone` / `apartment` | Subclass tables share the parent's primary key. |
| `Bill Item`, `Reminder` | composite primary keys `(bill_id, item_number)` / `(bill_id, reminder_number)` | Weak entities: their identifiers are only unique inside a bill. |
| `Refund` + *Is allocated* | `refund` + `allocation(allocated_amount, amount_disbursed)` | The difference between the two amounts is the money still owed back. |

```mermaid
erDiagram
    person ||--o| owner : "is a"
    person ||--o| occupant : "is a"
    person ||--o| manager : "is a"
    owner ||--o{ owns : ""
    accommodation ||--o{ owns : ""
    accommodation ||--o{ occupancy : "For"
    occupant ||--o{ occupancy : "Has"
    accommodation ||--o{ bill : "BilledTo"
    bill ||--|{ bill_item : "Contains"
    charge_category ||--o{ bill_item : "CategorisedAs"
    bill ||--o{ payment : "Pays"
    person ||--o{ payment : "Makes"
    bill ||--o{ reminder : "HasReminder"
    bill_item ||--o{ refund : "Refunds"
    refund ||--o{ allocation : "IsAllocated"
    person ||--o{ allocation : ""
```

## The four scenarios

| Scenario | Implementation | Core logic |
|---|---|---|
| 1. Current occupants and their shares | `Scenarios.currentOccupants` | `start_date <= today <= end_date`; also reports dwelling type, owner and whether the shares add up to 100%. |
| 2. Who pays a bill, and how much | `Scenarios.billSplit` | Occupants **at issue date**; `EQUAL` divides by headcount, `PROPORTIONAL` normalises by the sum of fractions; the rounding remainder goes to the last payer so the shares sum to the item amount. |
| 3. Taxable items and total tax | `Scenarios.billTax` | `SUM(amount * tax_rate)`; `tax_rate = 0` means exempt. |
| 4. Payment history and settlement | `Scenarios.billHistory` | `net = items + tax - refunds`; settled when `paid >= net`; also lists reminders and undisbursed refund shares. |

`sql/scenarios.sql` contains the same four queries as plain SQL for reports and review.

## Edge cases covered by the demo data

| Bill | Situation | Expected result |
|---|---|---|
| B01 | Two occupants, proportional split | 120 / 80 on a 200 item |
| B02 | Taxable and exempt items | tax 20 + 10 + 0 = 30 |
| B03 | Three payments, one reminder, a 30 refund | net 270, paid 300 -> settled, 30 overpaid |
| B04 | Owner living in their own house pays water | owner-occupant pays 120 |
| B05 | Vacant unit: nobody occupies it on the issue date | owner pays the whole 90 |
| B06 | Owner-issued rent on the owner's own home | nobody pays; the owner pays no self-rent |

## Constraints left to the application layer

Two rules cannot be expressed with `CHECK` because they combine the item category, the
dwelling type and who issued the bill across several tables:

1. a `rent` item may only appear on a bill issued by the owner of that property;
2. a `manager fee` item may only appear on an apartment bill.

They are documented in `schema.sql` and enforced (where relevant) in the application,
which is the same conclusion the group reached in the written report: describe the rule
rather than bend the diagram to fit it.

## Design notes

- Plain JDBC with `PreparedStatement` everywhere; no ORM, so every query is visible and
  explainable.
- Surrogate `SERIAL` keys alongside real business keys (`unique_identifier`, BSB + account).
- Money is `NUMERIC(12,2)` and every calculation uses `BigDecimal` with `HALF_UP`.
- Demo dates are generated relative to `CURRENT_DATE`, so the dataset never goes stale.
- Console tables align by display width, counting CJK characters as two columns.

## Group contribution

This was a group deliverable. The ER model, the modelling decisions and the written
justification were produced collaboratively by the whole team; this repository packages
the resulting relational schema and the application logic that implements it.

If you reuse the schema or the scenario queries, please credit the group.
