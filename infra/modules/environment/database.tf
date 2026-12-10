resource "aws_db_subnet_group" "main" {
  name       = local.name
  subnet_ids = aws_subnet.data[*].id
}

resource "aws_db_parameter_group" "main" {
  name   = "${local.name}-pg16"
  family = "postgres16"

  parameter {
    name  = "rds.force_ssl"
    value = "1"
  }
  parameter {
    name  = "log_min_duration_statement"
    value = "1000"
  }
  parameter {
    name  = "log_connections"
    value = "1"
  }
}

# The password exists only during apply: it is written to RDS and to Secrets Manager
# through write-only attributes and never stored in Terraform state or plan files.
ephemeral "random_password" "db" {
  length  = 40
  special = false
}

# Runtime login of the API (see secrets.tf). Rotated together with the master password.
ephemeral "random_password" "db_app" {
  length  = 40
  special = false
}

locals {
  db_app_username = "payops_app_user"
}

resource "aws_db_instance" "main" {
  identifier     = local.name
  engine         = "postgres"
  engine_version = "16"
  instance_class = var.db.instance_class
  db_name        = "payops360"
  username       = "payops"

  password_wo         = ephemeral.random_password.db.result
  password_wo_version = var.db_password_version

  allocated_storage     = var.db.allocated_storage
  max_allocated_storage = var.db.max_allocated_storage
  storage_type          = "gp3"
  storage_encrypted     = true
  kms_key_id            = aws_kms_key.main.arn

  db_subnet_group_name   = aws_db_subnet_group.main.name
  vpc_security_group_ids = [aws_security_group.db.id]
  parameter_group_name   = aws_db_parameter_group.main.name
  publicly_accessible    = false
  multi_az               = var.db.multi_az

  # Point-in-time recovery to any second inside the retention window.
  backup_retention_period  = var.db.backup_retention_days
  backup_window            = "00:00-01:00"
  maintenance_window       = "fri:02:00-fri:03:00"
  copy_tags_to_snapshot    = true
  delete_automated_backups = false

  deletion_protection       = var.db.deletion_protection
  skip_final_snapshot       = false
  final_snapshot_identifier = "${local.name}-final"

  auto_minor_version_upgrade            = true
  performance_insights_enabled          = true
  performance_insights_kms_key_id       = aws_kms_key.main.arn
  performance_insights_retention_period = 7
  enabled_cloudwatch_logs_exports       = ["postgresql", "upgrade"]
  iam_database_authentication_enabled   = true

  tags = { Backup = local.name }
}
