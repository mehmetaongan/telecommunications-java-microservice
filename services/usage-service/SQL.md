# Quota consistency

The package lookup runs outside the write transaction. PostgreSQL `ON CONFLICT DO NOTHING` preserves the first quota if two initializations race. The service then reads the current balance.

Consumption locks the subscription's quota row before looking up the event. Under PostgreSQL READ COMMITTED, the next request sees the previous transaction's result. The conditional debit and event insert share a local transaction. The HTTP layer returns 422 only after the rejection has been committed.

JPQL named parameters and JDBC placeholders separate values from SQL. PostgreSQL RETURNING captures the database timestamp for the initial result and subsequent history queries. History uses the subscription and sequence index and reads at most one row beyond the requested page size.
