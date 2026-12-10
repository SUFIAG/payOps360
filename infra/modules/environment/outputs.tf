output "alb_dns_name" {
  description = "Point domain_name (CNAME or alias record) here"
  value       = aws_lb.main.dns_name
}

output "ecs_cluster" {
  value = aws_ecs_cluster.main.name
}

output "ecs_services" {
  value = { backend = aws_ecs_service.backend.name, frontend = aws_ecs_service.frontend.name }
}

output "task_definition_families" {
  value = {
    backend  = aws_ecs_task_definition.backend.family
    frontend = aws_ecs_task_definition.frontend.family
    migrate  = aws_ecs_task_definition.migrate.family
  }
}

output "app_secret_arn" {
  description = "Fill with scripts/aws/put-app-secrets.sh"
  value       = aws_secretsmanager_secret.app.arn
}

output "db_endpoint" {
  value = aws_db_instance.main.address
}

output "backup_vault" {
  value = aws_backup_vault.main.name
}

output "ops_topic_arn" {
  value = aws_sns_topic.ops.arn
}
