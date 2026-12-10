-- Tap Payments connector (GCC: Saudi Arabia, UAE, Kuwait, Bahrain, Qatar, Oman; mada, KNET, Benefit,
-- Apple Pay, STC Pay and cards).
ALTER TABLE provider_connections DROP CONSTRAINT provider_connections_connector_type_check;
ALTER TABLE provider_connections ADD CONSTRAINT provider_connections_connector_type_check
    CHECK (connector_type IN ('STRIPE', 'CHECKOUT', 'TAP'));
