terraform {
  backend "gcs" {
    bucket = "travel-buddy-498722-terraform-state"
    # Using workspaces, Terraform automatically appends /env/<workspace_name> to the path!
    prefix = "env"
  }
}
