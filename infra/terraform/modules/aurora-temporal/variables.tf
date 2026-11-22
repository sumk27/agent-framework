variable "environment" {
  type        = string
  default     = "prod"
  description = "Deployment environment"
}

variable "database_subnet_ids" {
  type        = list(string)
  description = "Private subnet IDs across at least 2 AZs for Aurora"
}

variable "db_security_group_id" {
  type        = string
  description = "Security group allowing inbound port 5432 from ECS/EKS tasks"
}

variable "postgres_version" {
  type        = string
  default     = "16.1"
  description = "Aurora PostgreSQL engine version"
}

variable "database_name" {
  type        = string
  default     = "temporal"
  description = "Default database name for Temporal workflow history"
}

variable "master_username" {
  type        = string
  default     = "temporal_admin"
  description = "Master DB username"
}

variable "master_password" {
  type        = string
  sensitive   = true
  description = "Master DB password (must be secured via AWS Secrets Manager in production)"
}

variable "min_acu" {
  type        = number
  default     = 0.5
  description = "Minimum Aurora Capacity Units (0.5 ACU = 1 GB RAM)"
}

variable "max_acu" {
  type        = number
  default     = 8.0
  description = "Maximum Aurora Capacity Units for autoscaling burst"
}

variable "cluster_instance_count" {
  type        = number
  default     = 2
  description = "Number of cluster instances for Multi-AZ high availability"
}

variable "deletion_protection" {
  type        = bool
  default     = true
  description = "Protect database cluster from accidental deletion"
}

variable "backup_retention_period" {
  type        = number
  default     = 7
  description = "Continuous backup retention in days"
}

variable "kms_key_arn" {
  type        = string
  default     = null
  description = "KMS Customer Managed Key ARN for at-rest storage encryption"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Resource tags"
}
