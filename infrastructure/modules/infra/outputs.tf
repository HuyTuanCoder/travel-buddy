# These outputs are consumed by the app module to auto-wire env vars.
# This is how Terraform eliminates manual env var mapping.

output "vpc_connector_id" {
  description = "VPC connector for Cloud Run → private IP access"
  value       = google_vpc_access_connector.connector.id
}

output "db_private_ip" {
  description = "Cloud SQL private IP address"
  value       = google_sql_database_instance.main.private_ip_address
}

output "db_connection_url" {
  description = "Full JDBC connection URL (auto-wired, you never type this)"
  value       = "jdbc:postgresql://${google_sql_database_instance.main.private_ip_address}:5432/travelbuddy_db"
}

output "db_async_url" {
  description = "AsyncPG connection URL for FastAPI (auto-wired)"
  value       = "postgresql+asyncpg://travelbuddy_user:${var.db_password}@${google_sql_database_instance.main.private_ip_address}:5432/travelbuddy_db"
  sensitive   = true
}

output "redis_host" {
  description = "Memorystore Redis host (auto-wired)"
  value       = google_redis_instance.main.host
}

output "redis_url" {
  description = "Full Redis URL (auto-wired)"
  value       = "redis://${google_redis_instance.main.host}:6379/0"
}

output "vm_internal_ip" {
  description = "GCE VM private IP (RabbitMQ, Qdrant, Langfuse)"
  value       = google_compute_instance.infra_vm.network_interface[0].network_ip
}

output "rabbitmq_url" {
  description = "RabbitMQ AMQP URL (auto-wired)"
  value       = "amqp://enterprise_user:${var.rabbitmq_password}@${google_compute_instance.infra_vm.network_interface[0].network_ip}:5672//"
  sensitive   = true
}

output "qdrant_url" {
  description = "Qdrant HTTP URL (auto-wired)"
  value       = "http://${google_compute_instance.infra_vm.network_interface[0].network_ip}:6333"
}

output "langfuse_url" {
  description = "Langfuse URL (auto-wired)"
  value       = "http://${google_compute_instance.infra_vm.network_interface[0].network_ip}:3000"
}

output "secret_ids" {
  description = "Map of secret name → Secret Manager resource ID"
  value       = { for k, v in google_secret_manager_secret.secrets : k => v.id }
}
