variable "env" {
  description = "Environment name (alpha, prod)"
  type        = string
}

variable "project_id" {
  type    = string
  default = "travel-buddy-498722"
}

variable "region" {
  type    = string
  default = "us-central1"
}

variable "image_tag" {
  type    = string
  default = "latest"
}

# --- Database & Infra Scaling ---
variable "db_tier" { type = string }
variable "db_ha" { type = bool }
variable "db_disk_size" { type = number }
variable "redis_memory_gb" { type = number }
variable "vm_machine_type" { type = string }

# --- Cloud Run Scaling ---
variable "app_min_instances" { type = number }
variable "app_max_instances" { type = number }
variable "agent_min_instances" { type = number }
variable "agent_max_instances" { type = number }

# --- Secrets ---
variable "db_password" {
  type      = string
  sensitive = true
}

variable "rabbitmq_password" {
  type      = string
  sensitive = true
}

variable "jwt_secret" {
  type      = string
  sensitive = true
}

variable "google_maps_api_key" {
  type      = string
  sensitive = true
}

variable "tavily_api_key" {
  type      = string
  sensitive = true
}

variable "langfuse_public_key" {
  type      = string
  sensitive = true
}

variable "langfuse_secret_key" {
  type      = string
  sensitive = true
}
