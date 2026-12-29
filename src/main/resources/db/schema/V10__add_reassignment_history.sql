-- Distinguishes reassignment events from status changes. Additive: existing rows become STATUS_CHANGE.
ALTER TABLE work_order_status_history
    ADD COLUMN event_type VARCHAR(30) NOT NULL DEFAULT 'STATUS_CHANGE',
    ADD COLUMN previous_technician_id UUID,
    ADD COLUMN previous_technician_name VARCHAR(120),
    ADD COLUMN next_technician_id UUID,
    ADD COLUMN next_technician_name VARCHAR(120);

ALTER TABLE work_order_status_history
    ADD CONSTRAINT chk_history_event_type CHECK (event_type IN ('STATUS_CHANGE', 'REASSIGNMENT')),
    ADD CONSTRAINT chk_history_reassignment CHECK (
        event_type <> 'REASSIGNMENT'
        OR (previous_technician_id IS NOT NULL AND previous_technician_name IS NOT NULL
            AND next_technician_id IS NOT NULL AND next_technician_name IS NOT NULL));