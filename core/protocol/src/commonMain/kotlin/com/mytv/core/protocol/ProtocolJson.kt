package com.mytv.core.protocol

import kotlinx.serialization.json.Json

object ProtocolJson {
    val strict: Json =
        Json {
            encodeDefaults = true
            ignoreUnknownKeys = false
            explicitNulls = true
            prettyPrint = false
        }
}
