output "state_bucket" {
  value = aws_s3_bucket.state.bucket
}

output "ecr_repositories" {
  value = { for k, r in aws_ecr_repository.this : k => r.repository_url }
}

output "deploy_role_arns" {
  description = "Set each as the AWS_DEPLOY_ROLE_ARN variable of the matching GitHub environment"
  value       = { for k, r in aws_iam_role.deploy : k => r.arn }
}
