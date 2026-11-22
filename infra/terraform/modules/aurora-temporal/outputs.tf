output "cluster_endpoint" {
  value       = aws_rds_cluster.temporal.endpoint
  description = "Primary writer endpoint for Temporal connection"
}

output "cluster_reader_endpoint" {
  value       = aws_rds_cluster.temporal.reader_endpoint
  description = "Read-only replica endpoint"
}

output "database_name" {
  value       = aws_rds_cluster.temporal.database_name
  description = "Database name"
}

output "cluster_arn" {
  value       = aws_rds_cluster.temporal.arn
  description = "ARN of the Aurora cluster"
}
