ALTER TABLE refresh_sessions
    ADD COLUMN session_id UUID NOT NULL DEFAULT gen_random_uuid();

CREATE INDEX refresh_sessions_session_id_idx ON refresh_sessions (session_id);
