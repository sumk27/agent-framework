output "ecs_execution_role_arn" {
  value       = aws_iam_role.ecs_execution_role.arn
  description = "ARN of the ECS Execution Role"
}

output "task_role_arn" {
  value       = aws_iam_role.agent_task_role.arn
  description = "ARN of the Task / IRSA Role"
}

output "task_role_name" {
  value       = aws_iam_role.agent_task_role.name
  description = "Name of the Task Role"
}
