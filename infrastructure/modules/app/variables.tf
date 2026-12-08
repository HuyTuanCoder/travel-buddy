variable "env" {
  type = string
}

variable "name" {
  description = "Service name (e.g., api-gateway, user-service)"
  type        = string
}

variable "region" {
  type    = string
  default = "us-central1"
}

variable "image" {
  description = "Full Docker image URL from Artifact Registry"
  type        = string
}

variable "port" {
  description = "Container port"
  type        = number
  default     = 8080
}

variable "cpu" {
  type    = string
  default = "1"
}

variable "memory" {
  type    = string
  default = "512Mi"
}

variable "min_instances" {
  type    = number
  default = 0 # Scale to zero
}

variable "max_instances" {
  type    = number
  default = 3
}

variable "always_on" {
  description = "Keep CPU always allocated (required for SSE streaming)"
  type        = bool
  default     = false
}

variable "allow_public" {
  description = "Allow unauthenticated access"
  type        = bool
  default     = false
}

variable "vpc_connector_id" {
  description = "VPC connector for private IP access"
  type        = string
}

variable "env_vars" {
  description = "Map of environment variable name → value"
  type        = map(string)
  default     = {}
}

variable "secret_env_vars" {
  description = "Map of env var name → Secret Manager secret ID"
  type        = map(string)
  default     = {}
}

variable "depends" {
  description = "Explicit dependencies"
  type        = any
  default     = null
}
