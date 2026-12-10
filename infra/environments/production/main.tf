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
    key          = "production/terraform.tfstate"
    region       = "me-central-1"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "payops360", Environment = "production", ManagedBy = "terraform" }
  }
}

# Second region for disaster-recovery copies of backups.
provider "aws" {
  alias  = "dr"
  region = var.dr_region
  default_tags {
    tags = { Project = "payops360", Environment = "production", ManagedBy = "terraform" }
  }
}

module "environment" {
  source = "../../modules/environment"
  providers = {
    aws    = aws
    aws.dr = aws.dr
  }

  environment        = "production"
  vpc_cidr           = "10.50.0.0/16"
  az_count           = 3
  single_nat_gateway = false

  domain_name              = var.domain_name
  operator_organization_id = var.operator_organization_id
  waf_enforce              = var.waf_enforce
  certificate_arn          = var.certificate_arn
  backend_image            = var.backend_image
  frontend_image           = var.frontend_image
  smtp_host                = var.smtp_host
  alarm_email              = var.alarm_email

  backend  = { cpu = 2048, memory = 4096, desired_count = 3 }
  frontend = { cpu = 512, memory = 1024, desired_count = 3 }

  cache = {
    node_type = "cache.r7g.large"
    replicas  = 1
  }

  db = {
    instance_class        = "db.r7g.large"
    allocated_storage     = 200
    max_allocated_storage = 2000
    multi_az              = true
    backup_retention_days = 35
    deletion_protection   = true
  }

  backup = { daily_retention_days = 35, monthly_retention_days = 2555, copy_to_dr_region = true }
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
