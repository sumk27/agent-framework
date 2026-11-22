output "helm_release_status" {
  value       = helm_release.agent_platform.status
  description = "Status of the Helm release deployment"
}

output "namespace" {
  value       = kubernetes_namespace.agent_platform.metadata[0].name
  description = "Kubernetes namespace where the platform is deployed"
}
