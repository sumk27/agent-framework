variable "alb_name" {
  type        = string
  description = "Name of the Application Load Balancer"
}

variable "vpc_id" {
  type        = string
  description = "VPC ID where target groups are located"
}

variable "public_subnet_ids" {
  type        = list(string)
  description = "List of public subnet IDs for the ALB"
}

variable "alb_security_group_id" {
  type        = string
  description = "Security group ID for the ALB"
}

variable "enable_deletion_protection" {
  type        = bool
  default     = false
  description = "Protect ALB from accidental deletion"
}

variable "tags" {
  type        = map(string)
  default     = {}
  description = "Resource tags"
}
