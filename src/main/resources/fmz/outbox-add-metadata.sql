-- Run once before upgrading producers or workers that use an existing fmz_outbox.
ALTER TABLE fmz_outbox ADD COLUMN IF NOT EXISTS metadata_json TEXT;
