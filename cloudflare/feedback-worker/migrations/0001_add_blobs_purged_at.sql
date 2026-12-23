-- Migration: add blobs_purged_at column to feedback_items for 90-day snapshot/diagnostic blob auto-purge.
-- Execution order for existing D1 databases: run this migration BEFORE deploying the updated Worker code.
-- Fresh databases initialized from schema.sql already include this column.

ALTER TABLE feedback_items ADD COLUMN blobs_purged_at INTEGER;
