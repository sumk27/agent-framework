# Multi-Cloud Kubernetes Terraform Deployment Module (EKS / GKE / AKS / On-Prem)
terraform {
  required_version = ">= 1.5.0"
  required_providers {
    helm = {
      source  = "hashicorp/helm"
      version = "~> 2.13"
    }
    kubernetes = {
      source  = "hashicorp/kubernetes"
      version = "~> 2.30"
    }
  }
}

provider "helm" {
  kubernetes {
    config_path = var.kubeconfig_path
  }
}

provider "kubernetes" {
  config_path = var.kubeconfig_path
}

resource "kubernetes_namespace" "agent_platform" {
  metadata {
    name = var.k8s_namespace
    labels = {
      "app.kubernetes.io/part-of" = "agent-platform"
      "environment"               = var.environment
    }
  }
}

resource "helm_release" "agent_platform" {
  name       = "agent-platform"
  namespace  = kubernetes_namespace.agent_platform.metadata[0].name
  chart      = "${path.module}/../../../k8s/helm/agent-platform"
  version    = "1.0.0"

  values = [
    fileexists("${path.module}/../../../k8s/helm/agent-platform/values-${var.cloud_provider}.yaml") ?
    file("${path.module}/../../../k8s/helm/agent-platform/values-${var.cloud_provider}.yaml") :
    file("${path.module}/../../../k8s/helm/agent-platform/values.yaml")
  ]

  set {
    name  = "global.environment"
    value = var.environment
  }

  set {
    name  = "global.domain"
    value = var.domain_name
  }

  set {
    name  = "controlPlane.image.repository"
    value = var.control_plane_image_repo
  }

  set {
    name  = "controlPlane.image.tag"
    value = var.image_tag
  }

  set {
    name  = "pythonWorker.image.repository"
    value = var.python_worker_image_repo
  }

  set {
    name  = "pythonWorker.image.tag"
    value = var.image_tag
  }

  set {
    name  = "webUi.image.repository"
    value = var.web_ui_image_repo
  }

  set {
    name  = "webUi.image.tag"
    value = var.image_tag
  }
}
