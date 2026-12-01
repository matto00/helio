-- HEL-1901: a REST source's paged-read warning. `paging_warning` holds only the facts of an early stop
-- (reason, rowsRead, requestedPageSize, returnedPageSize, path; the message is composed on read) and is NULL when the
-- last conclusive read did not stop early. `paging_observed_at` is when that read's fetch completed, stored for clean
-- reads too, so an older observation can never overwrite a newer one (set or clear). Neither touches `updated_at`.
ALTER TABLE data_sources
    ADD COLUMN paging_warning     JSONB       NULL,
    ADD COLUMN paging_observed_at TIMESTAMPTZ NULL;
