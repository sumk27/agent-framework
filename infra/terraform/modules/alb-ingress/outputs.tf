output "alb_arn" {
  value       = aws_lb.main.arn
  description = "ARN of the Application Load Balancer"
}

output "alb_dns_name" {
  value       = aws_lb.main.dns_name
  description = "Public DNS name of the ALB"
}

output "control_plane_target_group_arn" {
  value       = aws_lb_target_group.control_plane.arn
  description = "Target group ARN for Control Plane"
}

output "web_ui_target_group_arn" {
  value       = aws_lb_target_group.web_ui.arn
  description = "Target group ARN for Web UI"
}
