output "cluster_id" {
  value       = aws_ecs_cluster.main.id
  description = "ID of the ECS cluster"
}

output "cluster_name" {
  value       = aws_ecs_cluster.main.name
  description = "Name of the ECS cluster"
}

output "control_plane_service_name" {
  value       = aws_ecs_service.control_plane.name
  description = "Name of the Control Plane ECS Service"
}

output "python_worker_service_name" {
  value       = aws_ecs_service.python_worker.name
  description = "Name of the Python Worker ECS Service"
}

output "web_ui_service_name" {
  value       = aws_ecs_service.web_ui.name
  description = "Name of the Web UI ECS Service"
}
