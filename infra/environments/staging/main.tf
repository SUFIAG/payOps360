terraform {
  required_version = ">= 1.11"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.7"
    }
  }
  # Bucket from infra/bootstrap (output state_bucket). Partial config: pass the bucket with
  #   terraform init -backend-config="bucket=payops360-tfstate-<account-id>"
  backend "s3" {
    key          = "staging/terraform.tfstate"
    region       = "me-central-1"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "payops360", Environment = "staging", ManagedBy = "terraform" }
  }
}

# Second region for disaster-recovery copies of backups.
provider "aws" {
  alias  = "dr"
  region = var.dr_region
  default_tags {
    tags = { Project = "payops360", Environment = "staging", ManagedBy = "terraform" }
  }
}

module "environment" {
  source = "../../modules/environment"
  providers = {
    aws    = aws
    aws.dr = aws.dr
  }

  environment        = "staging"
  vpc_cidr           = "10.40.0.0/16"
  az_count           = 2
  single_nat_gateway = true

  domain_name              = var.domain_name
  operator_organization_id = var.operator_organization_id
  waf_enforce              = var.waf_enforce
  certificate_arn          = var.certificate_arn
  backend_image            = var.backend_image
  frontend_image           = var.frontend_image
  smtp_host                = var.smtp_host
  alarm_email              = var.alarm_email

  backend  = { cpu = 1024, memory = 2048, desired_count = 1 }
  frontend = { cpu = 512, memory = 1024, desired_count = 1 }

  db = {
    instance_class        = "db.t4g.medium"
    allocated_storage     = 50
    max_allocated_storage = 200
    multi_az              = false
    backup_retention_days = 7
    deletion_protection   = false
  }

  backup = { daily_retention_days = 14, monthly_retention_days = 90, copy_to_dr_region = false }

  # Short lock on staging: anchors (and so the bucket) cannot be removed before it ends.
  audit_anchor_retention_days = 14
}

output "alb_dns_name" {
  value = module.environment.alb_dns_name
}

output "ecs_cluster" {
  value = module.environment.ecs_cluster
}

output "app_secret_arn" {
  value = module.environment.app_secret_arn
}

output "backup_vault" {
  value = module.environment.backup_vault
}
