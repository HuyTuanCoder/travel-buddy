output "service_url" {
  description = "The auto-generated Cloud Run URL for this service"
  value       = google_cloud_run_v2_service.service.uri
}

output "service_name" {
  value = google_cloud_run_v2_service.service.name
}
