package com.luma.local.domain

/** Stable IDs allow multiple endpoints of the same provider without sharing credentials. */
data class CloudConnection(val id: String, val name: String, val config: CloudSettings)
