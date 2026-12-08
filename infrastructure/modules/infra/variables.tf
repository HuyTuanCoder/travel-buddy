variable "env" {
  description = "Environment name (alpha, prod)"
  type        = string
}

variable "project_id" {
  description = "GCP Project ID"
  type        = string
}

variable "region" {
  description = "GCP Region"
  type        = string
}

# --- Database ---
variable "db_tier" {
  description = "Cloud SQL machine type"
  type        = string
  default     = "db-f1-micro"
}

variable "db_ha" {
  description = "Enable High Availability for Cloud SQL"
  type        = bool
  default     = false
}

variable "db_disk_size" {
  description = "Cloud SQL disk size in GB"
  type        = number
  default     = 10
}

variable "db_password" {
  description = "PostgreSQL root password"
  type        = string
  sensitive   = true
}

# --- Redis ---
variable "redis_memory_gb" {
  description = "Memorystore Redis memory in GB"
  type        = number
  default     = 1
}

# --- GCE VM ---
variable "vm_machine_type" {
  description = "Machine type for infra VM (RabbitMQ, Qdrant, Langfuse)"
  type        = string
  default     = "e2-standard-2"
}

variable "rabbitmq_password" {
  description = "RabbitMQ password"
  type        = string
  sensitive   = true
}

# --- Secrets ---
variable "app_secrets" {
  description = "Map of secret name → value (from .env.production)"
  type        = map(string)
  sensitive   = true
  default     = {}
}
