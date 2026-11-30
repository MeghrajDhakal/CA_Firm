-- Task open pool support: allow NULL tasks.assigned_to_id with deadline partial index.

ALTER TABLE tasks
    ALTER COLUMN assigned_to_id DROP NOT NULL;

CREATE INDEX IF NOT EXISTS idx_tasks_assigned_to_id
    ON tasks (assigned_to_id);

CREATE INDEX IF NOT EXISTS idx_tasks_open_pool_deadline
    ON tasks (deadline ASC)
    WHERE assigned_to_id IS NULL;
