resource "aws_ecs_cluster" "main" {
  name = local.name
  setting {
    name  = "containerInsights"
    value = "enhanced"
  }
}

resource "aws_ecs_cluster_capacity_providers" "main" {
  cluster_name       = aws_ecs_cluster.main.name
  capacity_providers = ["FARGATE"]
  default_capacity_provider_strategy {
    capacity_provider = "FARGATE"
    weight            = 1
  }
}

# Service Connect gives the web console a stable address for the API: http://backend:8417.
resource "aws_service_discovery_http_namespace" "main" {
  name = local.name
}

resource "aws_cloudwatch_log_group" "app" {
  for_each          = toset(["backend", "frontend"])
  name              = "/payops360/${var.environment}/${each.key}"
  retention_in_days = var.log_retention_days
  kms_key_id        = aws_kms_key.main.arn
}

# ---------------------------------------------------------------- IAM

data "aws_iam_policy_document" "ecs_tasks_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

# Used by the ECS agent: pull images, write logs, read the secrets injected as env vars.
resource "aws_iam_role" "execution" {
  name               = "${local.name}-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution_secrets" {
  name = "secrets"
  role = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["secretsmanager:GetSecretValue"]
        Resource = [aws_secretsmanager_secret.db.arn, aws_secretsmanager_secret.app.arn]
      },
      {
        Effect   = "Allow"
        Action   = ["kms:Decrypt"]
        Resource = [aws_kms_key.main.arn]
      },
    ]
  })
}

# Runtime identity of the containers. No AWS API permissions yet: grant per need.
resource "aws_iam_role" "task" {
  for_each           = toset(["backend", "frontend"])
  name               = "${local.name}-${each.key}-task"
  assume_role_policy = data.aws_iam_policy_document.ecs_tasks_trust.json
}

# ---------------------------------------------------------------- backend

locals {
  # SMTP (e.g. Amazon SES) only when a host is configured; without it the app logs
  # e-mails without content. Credentials live in the app secret.
  mail_environment = var.smtp_host == "" ? [] : [
    { name = "SPRING_MAIL_HOST", value = var.smtp_host },
    { name = "SPRING_MAIL_PORT", value = "587" },
    { name = "SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_REQUIRED", value = "true" },
  ]
  mail_secrets = var.smtp_host == "" ? [] : [
    { name = "SPRING_MAIL_USERNAME", valueFrom = "${aws_secretsmanager_secret.app.arn}:SPRING_MAIL_USERNAME::" },
    { name = "SPRING_MAIL_PASSWORD", valueFrom = "${aws_secretsmanager_secret.app.arn}:SPRING_MAIL_PASSWORD::" },
  ]
}

resource "aws_ecs_task_definition" "backend" {
  family                   = "${local.name}-backend"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.backend.cpu
  memory                   = var.backend.memory
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task["backend"].arn
  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }
  volume {
    name = "tmp"
  }

  container_definitions = jsonencode([{
    name                   = "backend"
    image                  = var.backend_image
    essential              = true
    readonlyRootFilesystem = true
    user                   = "10001:10001"
    portMappings           = [{ name = "api", containerPort = 8417, protocol = "tcp", appProtocol = "http" }]
    mountPoints            = [{ sourceVolume = "tmp", containerPath = "/tmp" }]
    environment = concat([
      { name = "SPRING_PROFILES_ACTIVE", value = "prod" },
      { name = "DB_URL", value = "jdbc:postgresql://${aws_db_instance.main.address}:5432/payops360?sslmode=require" },
      { name = "ALLOWED_ORIGINS", value = "https://${var.domain_name}" },
      { name = "APP_BASE_URL", value = "https://${var.domain_name}" },
      { name = "SSO_PUBLIC_BASE_URL", value = "https://${var.domain_name}" },
      { name = "PAYOPS_OPERATOR_ORGANIZATION_ID", value = var.operator_organization_id },
      { name = "TRUSTED_PROXIES", value = local.trusted_proxies },
      { name = "REDIS_ENABLED", value = "true" },
      { name = "REDIS_HOST", value = aws_elasticache_replication_group.main.primary_endpoint_address },
      { name = "REDIS_TLS", value = "true" },
      # Migrations run in the separate migrate task; the API only checks the schema version.
      { name = "SPRING_FLYWAY_ENABLED", value = "false" },
      { name = "AUDIT_ANCHOR_BUCKET", value = aws_s3_bucket.audit_anchors.id },
      { name = "AWS_REGION", value = data.aws_region.current.region },
    ], local.observability_environment, local.mail_environment)
    secrets = concat([
      # The least-privilege runtime login only. The schema owner's credentials are given to
      # the migrate task alone.
      { name = "DB_USERNAME", valueFrom = "${aws_secretsmanager_secret.db.arn}:app_username::" },
      { name = "DB_PASSWORD", valueFrom = "${aws_secretsmanager_secret.db.arn}:app_password::" },
      { name = "JWT_SECRET", valueFrom = "${aws_secretsmanager_secret.app.arn}:JWT_SECRET::" },
      { name = "DATA_ENCRYPTION_KEY", valueFrom = "${aws_secretsmanager_secret.app.arn}:DATA_ENCRYPTION_KEY::" },
      { name = "AUDIT_HMAC_KEYS", valueFrom = "${aws_secretsmanager_secret.app.arn}:AUDIT_HMAC_KEYS::" },
      { name = "ANTHROPIC_API_KEY", valueFrom = "${aws_secretsmanager_secret.app.arn}:ANTHROPIC_API_KEY::" },
    ], local.mail_secrets)
    healthCheck = {
      command     = ["CMD-SHELL", "curl -fs http://127.0.0.1:8417/actuator/health/liveness || exit 1"]
      interval    = 30
      timeout     = 5
      retries     = 3
      startPeriod = 120
    }
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.app["backend"].name
        awslogs-region        = data.aws_region.current.region
        awslogs-stream-prefix = "backend"
      }
    }
  }, local.otel_collector_container])
}

# One-shot schema migration, run by the deploy workflow before each backend rollout
# (aws ecs run-task, same image, command "migrate"). It holds the schema owner's
# credentials, applies Flyway migrations, provisions the runtime login and exits.
resource "aws_ecs_task_definition" "migrate" {
  family                   = "${local.name}-migrate"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 512
  memory                   = 1024
  execution_role_arn       = aws_iam_role.execution.arn
  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }
  volume {
    name = "tmp"
  }

  container_definitions = jsonencode([{
    name                   = "migrate"
    image                  = var.backend_image
    command                = ["migrate"]
    essential              = true
    readonlyRootFilesystem = true
    user                   = "10001:10001"
    mountPoints            = [{ sourceVolume = "tmp", containerPath = "/tmp" }]
    environment = [
      { name = "DB_URL", value = "jdbc:postgresql://${aws_db_instance.main.address}:5432/payops360?sslmode=require" },
    ]
    secrets = [
      { name = "SPRING_FLYWAY_USER", valueFrom = "${aws_secretsmanager_secret.db.arn}:username::" },
      { name = "SPRING_FLYWAY_PASSWORD", valueFrom = "${aws_secretsmanager_secret.db.arn}:password::" },
      { name = "DB_USERNAME", valueFrom = "${aws_secretsmanager_secret.db.arn}:app_username::" },
      { name = "DB_PASSWORD", valueFrom = "${aws_secretsmanager_secret.db.arn}:app_password::" },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.app["backend"].name
        awslogs-region        = data.aws_region.current.region
        awslogs-stream-prefix = "migrate"
      }
    }
  }])
}

resource "aws_ecs_service" "backend" {
  name                   = "backend"
  cluster                = aws_ecs_cluster.main.id
  task_definition        = aws_ecs_task_definition.backend.arn
  desired_count          = var.backend.desired_count
  launch_type            = "FARGATE"
  enable_execute_command = false
  propagate_tags         = "SERVICE"

  # Rolling deploy: start new tasks before stopping old ones; roll back automatically
  # if the new tasks never become healthy.
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = aws_subnet.app[*].id
    security_groups  = [aws_security_group.backend.id]
    assign_public_ip = false
  }

  service_connect_configuration {
    enabled   = true
    namespace = aws_service_discovery_http_namespace.main.arn
    service {
      port_name      = "api"
      discovery_name = "backend"
      client_alias {
        port     = 8417
        dns_name = "backend"
      }
    }
  }

  lifecycle {
    # CI registers new task definition revisions on every release.
    ignore_changes = [task_definition, desired_count]
  }
}

# ---------------------------------------------------------------- frontend

resource "aws_ecs_task_definition" "frontend" {
  family                   = "${local.name}-frontend"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.frontend.cpu
  memory                   = var.frontend.memory
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task["frontend"].arn
  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }

  container_definitions = jsonencode([{
    name         = "frontend"
    image        = var.frontend_image
    essential    = true
    user         = "10001:10001"
    portMappings = [{ name = "web", containerPort = 3417, protocol = "tcp", appProtocol = "http" }]
    healthCheck = {
      command     = ["CMD-SHELL", "wget -q -O /dev/null http://127.0.0.1:3417/login || exit 1"]
      interval    = 30
      timeout     = 5
      retries     = 3
      startPeriod = 30
    }
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.app["frontend"].name
        awslogs-region        = data.aws_region.current.region
        awslogs-stream-prefix = "frontend"
      }
    }
  }])
}

resource "aws_ecs_service" "frontend" {
  name            = "frontend"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.frontend.arn
  desired_count   = var.frontend.desired_count
  launch_type     = "FARGATE"
  propagate_tags  = "SERVICE"

  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = aws_subnet.app[*].id
    security_groups  = [aws_security_group.frontend.id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.frontend.arn
    container_name   = "frontend"
    container_port   = 3417
  }

  # Client-only: resolves http://backend:8417.
  service_connect_configuration {
    enabled   = true
    namespace = aws_service_discovery_http_namespace.main.arn
  }

  depends_on = [aws_lb_listener.https, aws_ecs_service.backend]

  lifecycle {
    ignore_changes = [task_definition, desired_count]
  }
}
