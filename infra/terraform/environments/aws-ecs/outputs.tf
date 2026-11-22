output "alb_dns_name" {
  value       = module.alb.alb_dns_name
  description = "Public ALB DNS endpoint for the Agent Platform Web UI & API"
}

output "ecs_cluster_name" {
  value       = module.ecs.cluster_name
  description = "Name of the ECS cluster"
}

output "dynamodb_specs_table" {
  value       = module.dynamodb.specs_table_name
  description = "Name of DynamoDB table for Agent Specs"
}

output "s3_claim_check_bucket" {
  value       = module.s3_claim_check.bucket_name
  description = "Name of S3 claim-check storage bucket"
}
