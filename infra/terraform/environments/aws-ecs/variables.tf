variable "aws_region" {
  type        = string
  default     = "us-east-1"
  description = "Target AWS region"
}

variable "environment" {
  type        = string
  default     = "prod"
  description = "Target environment (dev, staging, prod)"
}

variable "vpc_cidr" {
  type        = string
  default     = "10.0.0.0/16"
  description = "VPC CIDR block"
}

variable "control_plane_image" {
  type        = string
  description = "ECR Image URI for Control Plane (Java 25)"
}

variable "python_worker_image" {
  type        = string
  description = "ECR Image URI for Python AI Worker (Python 3.14)"
}

variable "web_ui_image" {
  type        = string
  description = "ECR Image URI for React Web UI"
}

variable "redis_uri" {
  type        = string
  default     = "redis://elasticache.private:6379"
  description = "Redis endpoint URI"
}

variable "kafka_bootstrap_servers" {
  type        = string
  default     = "b-1.msk.private:9092,b-2.msk.private:9092"
  description = "Kafka bootstrap brokers"
}

variable "temporal_target" {
  type        = string
  default     = "temporal.private:7233"
  description = "Temporal cluster endpoint"
}

variable "qdrant_url" {
  type        = string
  default     = "http://qdrant.private:6333"
  description = "Qdrant vector database URL"
}
