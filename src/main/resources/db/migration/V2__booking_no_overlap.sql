-- Last line of defence against double booking, enforced by PostgreSQL itself.
--
-- For two rows with the same court_id (WITH =) whose time ranges overlap (WITH &&),
-- the second INSERT/UPDATE is rejected with SQLSTATE 23P01 (exclusion_violation).
--
-- '[)' = include the start, exclude the end, so 08:00-09:00 and 09:00-10:00 do NOT overlap.
-- WHERE (status <> 'CANCELLED'): a cancelled booking frees its slot for someone else.
-- btree_gist (installed in V1) is what lets a GiST index use "=" on a plain BIGINT column.
ALTER TABLE bookings
    ADD CONSTRAINT bookings_no_overlap
    EXCLUDE USING gist (
        court_id WITH =,
        tstzrange(start_time, end_time, '[)') WITH &&
    )
    WHERE (status <> 'CANCELLED');
