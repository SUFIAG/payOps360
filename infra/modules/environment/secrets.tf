# Database credentials, written once per db_password_version (see database.tf).
# username/password: the schema owner (RDS master), used only for Flyway migrations.
# app_username/app_password: the API's runtime login. The API's migration step creates it
# in the least-privilege payops_app role (no DDL, no trigger or RLS bypass).
resource "aws_secretsmanager_secret" "db" {
  name                    = "${local.name}/database"
  description             = "PayOps360 ${var.environment} PostgreSQL credentials"
  kms_key_id              = aws_kms_key.main.arn
  recovery_window_in_days = local.is_prd ? 30 : 7
}

resource "aws_secretsmanager_secret_version" "db" {
  secret_id = aws_secretsmanager_secret.db.id
  secret_string_wo = jsonencode({
    username     = aws_db_instance.main.username
    password     = ephemeral.random_password.db.result
    app_username = local.db_app_username
    app_password = ephemeral.random_password.db_app.result
  })
  secret_string_wo_version = var.db_password_version
}

# Application keys. Terraform creates the container only; values are generated and
# stored by scripts/aws/put-app-secrets.sh so they never pass through Terraform state.
# Keys: JWT_SECRET, DATA_ENCRYPTION_KEY, AUDIT_HMAC_KEYS, ANTHROPIC_API_KEY (may be empty), and
# SPRING_MAIL_USERNAME / SPRING_MAIL_PASSWORD when smtp_host is set.
resource "aws_secretsmanager_secret" "app" {
  name                    = "${local.name}/app"
  description             = "PayOps360 ${var.environment} application keys"
  kms_key_id              = aws_kms_key.main.arn
  recovery_window_in_days = local.is_prd ? 30 : 7
}
