output "specs_table_arn" {
  value       = aws_dynamodb_table.agent_specs.arn
  description = "ARN of the Agent Specs DynamoDB table"
}

output "specs_table_name" {
  value       = aws_dynamodb_table.agent_specs.name
  description = "Name of the Agent Specs DynamoDB table"
}

output "cluster_config_table_arn" {
  value       = aws_dynamodb_table.cluster_config.arn
  description = "ARN of the Cluster Config DynamoDB table"
}

output "cluster_config_table_name" {
  value       = aws_dynamodb_table.cluster_config.name
  description = "Name of the Cluster Config DynamoDB table"
}

output "security_store_table_arn" {
  value       = aws_dynamodb_table.security_store.arn
  description = "ARN of the Security Store DynamoDB table"
}

output "security_store_table_name" {
  value       = aws_dynamodb_table.security_store.name
  description = "Name of the Security Store DynamoDB table"
}
