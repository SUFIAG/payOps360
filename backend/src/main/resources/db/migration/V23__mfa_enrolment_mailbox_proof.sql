-- Phase 5 (finding #15): enrolling an authenticator during sign-in needs proof of the mailbox,
-- so a stolen password alone cannot bind the attacker's authenticator to the account.
ALTER TABLE user_action_tokens DROP CONSTRAINT IF EXISTS user_action_tokens_purpose_check;
ALTER TABLE user_action_tokens ADD CONSTRAINT user_action_tokens_purpose_check
    CHECK (purpose IN ('PASSWORD_RESET', 'INVITATION', 'EMAIL_VERIFICATION', 'MFA_ENROLMENT'));
-- "Was a mailbox link redeemed recently?" looks tokens up by consumption time.
CREATE INDEX IF NOT EXISTS ix_action_tokens_consumed ON user_action_tokens (user_id, consumed_at DESC)
    WHERE consumed_at IS NOT NULL;
