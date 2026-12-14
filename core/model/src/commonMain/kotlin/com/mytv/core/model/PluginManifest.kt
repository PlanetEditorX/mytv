package com.mytv.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class PluginType { CONTENT, FEATURE }

@Serializable
data class PluginPermissions(
    val network: List<String> = emptyList(),
)

@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: String,
    val type: PluginType,
    val capabilities: List<String> = emptyList(),
    val permissions: PluginPermissions = PluginPermissions(),
    val minAppVersion: String? = null,
    val entry: String = "main.js",
    val signature: String? = null,
)
