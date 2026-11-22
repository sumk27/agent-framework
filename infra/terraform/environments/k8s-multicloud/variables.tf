variable "kubeconfig_path" {
  type        = string
  default     = "~/.kube/config"
  description = "Path to kubeconfig file for the target cluster (EKS, GKE, AKS, or local)"
}

variable "k8s_namespace" {
  type        = string
  default     = "agent-platform"
  description = "Kubernetes namespace to deploy into"
}

variable "cloud_provider" {
  type        = string
  default     = "generic"
  description = "Target cloud provider: 'aws', 'gcp', 'azure', or 'generic'"
}

variable "environment" {
  type        = string
  default     = "prod"
  description = "Target environment (dev, staging, prod)"
}

variable "domain_name" {
  type        = string
  default     = "agentplatform.example.com"
  description = "Public domain name for the ingress"
}

variable "control_plane_image_repo" {
  type        = string
  default     = "agent-platform-control-plane"
  description = "Container image repository for Control Plane"
}

variable "python_worker_image_repo" {
  type        = string
  default     = "agent-platform-worker"
  description = "Container image repository for Python AI Worker"
}

variable "web_ui_image_repo" {
  type        = string
  default     = "agent-platform-web-ui"
  description = "Container image repository for Web UI"
}

variable "image_tag" {
  type        = string
  default     = "latest"
  description = "Image tag to deploy"
}
