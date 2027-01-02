-- HEL-2351: the earliest time of the next email to the owner that names a stuck account deletion; NULL until the first one.
-- Kept in the row, so the limit of one email a day holds for all instances and restarts and goes away with the job.
--
-- Additive only, no data DML. The table grant of V182 covers the column.

ALTER TABLE account_deletions ADD COLUMN owner_notice_after TIMESTAMPTZ NULL;
