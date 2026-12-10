ALTER TABLE workflow_nodes
    DROP CONSTRAINT workflow_nodes_node_type_check,
    ADD CONSTRAINT workflow_nodes_node_type_check
        CHECK (node_type IN ('START', 'END', 'TASK', 'APPROVAL', 'DECISION', 'PARALLEL_SPLIT', 'PARALLEL_JOIN'));

DROP INDEX execution_tokens_one_active_idx;

ALTER TABLE execution_tokens
    ADD COLUMN parent_token_id UUID,
    ADD CONSTRAINT execution_tokens_parent_fk FOREIGN KEY (instance_id, parent_token_id)
        REFERENCES execution_tokens (instance_id, id),
    ADD CONSTRAINT execution_tokens_parent_check CHECK (parent_token_id <> id);

CREATE INDEX execution_tokens_active_idx ON execution_tokens (instance_id, parent_token_id)
    WHERE finished_at IS NULL;
