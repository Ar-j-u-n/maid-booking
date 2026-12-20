-- Customers' reports about visits: complaints, damage claims and instant refunds, and how each was settled.
-- Money moved through the payments and the ledger as usual; this only records the report.
create table support_cases (
    id          text        primary key,
    customer_id text        not null,
    booking_id  text        not null,
    status      text        not null,
    opened_at   timestamptz not null,
    data        jsonb       not null
);
create index support_cases_customer on support_cases (customer_id, opened_at);
create index support_cases_booking on support_cases (booking_id);
create index support_cases_status on support_cases (status, opened_at);
