ALTER TABLE account_ban
    ADD COLUMN expires_at TIMESTAMPTZ CHECK (expires_at > applied_at);

ALTER TABLE case_enforcement
    ADD COLUMN release_trigger TEXT CHECK (release_trigger IN ('manual', 'expiry'));
