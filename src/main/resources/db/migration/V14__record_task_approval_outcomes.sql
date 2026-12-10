ALTER TABLE tasks ADD COLUMN approval_outcome VARCHAR(10), ADD COLUMN decision_comment TEXT;

ALTER TABLE tasks ADD CONSTRAINT tasks_approval_outcome_check CHECK (
    (approval_outcome IS NULL AND decision_comment IS NULL)
    OR (approval_outcome IN ('APPROVED', 'REJECTED') AND approval_outcome IS NOT NULL AND status = 'COMPLETED')
);
