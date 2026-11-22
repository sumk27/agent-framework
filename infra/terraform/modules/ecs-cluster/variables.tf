variable "cluster_name" {
  type        = string
  description = "Name of the ECS cluster"
}

variable "environment" {
  type        = string
  default     = "prod"
  description = "Deployment environment (dev, staging, prod)"
}

variable "aws_region" {
  type        = string
  default     = "us-east-1"
  description = "AWS region"
}

variable "private_subnet_ids" {
  type        = list(string)
  description = "List of private subnet IDs for ECS tasks"
}

variable "control_plane_security_group_id" {
  type        = string
  description = "Security group ID for control plane tasks"
}

variable "worker_security_group_id" {
  type        = string
  description = "Security group ID for python worker tasks"
}

variable "web_ui_security_group_id" {
  type        = string
  description = "Security group ID for web UI tasks"
}

variable "execution_role_arn" {
  type        = string
  description = "IAM Role ARN for ECS Task Execution"
}

variable "task_role_arn" {
  type        = string
  description = "IAM Role ARN for ECS Task permissions"
}

variable "control_plane_image" {
  type        = string
  description = "Container image URI for the Java 25 Control Plane"
}

variable "python_worker_image" {
  type        = string
  description = "Container image URI for the Python AI Worker"
}

variable "web_ui_image" {
  type        = string
  description = "Container image URI for the Web UI"
}

variable "control_plane_cpu" {
  type        = number
  default     = 1024
  description = "CPU units for control plane (1024 = 1 vCPU)"
}

variable "control_plane_memory" {
  type        = number
  default     = 2048
  description = "Memory in MB for control plane"
}

variable "python_worker_cpu" {
  type        = number
  default     = 1024
  description = "CPU units for python worker"
}

variable "python_worker_memory" {
  type        = number
  default     = 2048
  description = "Memory in MB for python worker"
}

variable "control_plane_desired_count" {
  type        = number
  default     = 2
  description = "Baseline desired tasks for control plane"
}

variable "control_plane_max_count" {
  type        = number
  default     = 10
  description = "Maximum tasks for control plane auto-scaling"
}

variable "python_worker_desired_count" {
  type        = number
  default     = 3
  description = "Baseline desired tasks for python worker fleet"
}

variable "python_worker_max_count" {
  type        = number
  default     = 30
  description = "Maximum tasks for python worker auto-scaling"
}

variable "control_plane_target_group_arn" {
  type        = string
  description = "Target group ARN for Control Plane"
}

variable "web_ui_target_group_arn" {
  type        = string
  description = "Target group ARN for Web UI"
}

variable "worker_service_registry_arn" {
  type        = string
  default     = null
  description = "AWS Cloud Map service discovery registry ARN for Python workers"
}

variable "worker_service_discovery_url" {
  type        = string
  default     = "http://worker.agentplatform.local:8000"
  description = "Internal endpoint URL used by control-plane to reach worker fleet"
}

variable "dynamodb_endpoint" {
  type        = string
  default     = ""
  description = "Custom DynamoDB endpoint (leave blank for AWS public endpoint)"
}

variable "redis_uri" {
  type        = string
  description = "Redis connection URI (e.g. redis://elasticache.private:6379)"
}

variable "kafka_bootstrap_servers" {
  type        = string
  description = "Kafka broker endpoints (e.g. b-1.msk.aws:9092,b-2.msk.aws:9092)"
}

variable "temporal_target" {
  type        = string
  default     = "temporal.internal:7233"
  description = "Temporal cluster endpoint"
}

variable "qdrant_url" {
  type        = string
  default     = "http://qdrant.internal:6333"
  description = "Qdrant vector database URL"
}

variable "extra_control_plane_env" {
  type        = list(map(string))
  default     = []
  description = "Additional environment variables for control-plane container"
}

variable "log_retention_days" {
  type        = number
  default     = 30
  description = "CloudWatch logs retention period in days"
}

variable "kms_key_arn" {
  type        = string
  default     = null
  description = "KMS Key ARN for log group encryption"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Resource tags"
}
